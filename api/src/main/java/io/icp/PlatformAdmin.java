package io.icp;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/platform")
@Transactional
class PlatformAdmin {
    private final CatalogStore store;
    private final InviteService invites;
    private final PasswordEncoder encoder;
    private final PlatformGate gate;

    PlatformAdmin(
            CatalogStore store, InviteService invites, PasswordEncoder encoder, PlatformGate gate) {
        this.store = store;
        this.invites = invites;
        this.encoder = encoder;
        this.gate = gate;
    }

    record TenantCreate(String code, String name, List<String> permissionCodes) {}

    record TenantEdit(String name, Boolean enabled, List<String> permissionCodes) {}

    record Enable(Boolean enabled) {}

    record Reset(String password) {}

    @GetMapping("/overview")
    Map<String, Object> overview(
            @AuthenticationPrincipal CurrentUser user, @RequestParam(defaultValue = "") String q) {
        gate.require(user);
        String search = q.strip();
        if (search.length() > 200) throw CatalogStore.invalid();
        var overview =
                store.one(
                        """
                        SELECT (SELECT count(*) FROM tenant) AS tenant_count,
                               (SELECT count(*) FROM account) AS account_count,
                               (SELECT count(*) FROM permission) AS permission_count
                        """);
        overview.put(
                "tenants",
                store.rows(
                        """
                        SELECT id, code, name, enabled, created_at
                        FROM tenant
                        WHERE strpos(lower(name), lower(?)) > 0 OR strpos(lower(code), lower(?)) > 0
                        ORDER BY created_at DESC, id LIMIT 6
                        """,
                        search,
                        search));
        return overview;
    }

    @GetMapping("/tenants")
    List<Map<String, Object>> tenants(@AuthenticationPrincipal CurrentUser user) {
        gate.require(user);
        var tenants =
                store.rows(
                        "select id,code,name,enabled,created_at from tenant order by created_at"
                                + " desc,id");
        for (var t : tenants) {
            var tenantId = (UUID) t.get("id");
            store.context(tenantId, user.id());
            t.put("permissionCodes", store.entitled(tenantId));
        }
        return tenants;
    }

    @PostMapping("/tenants")
    Map<String, Object> createTenant(
            @AuthenticationPrincipal CurrentUser user, @RequestBody TenantCreate req) {
        gate.require(user);
        String code = CatalogStore.requiredText(req.code(), 64);
        if (!code.matches("[A-Za-z0-9][A-Za-z0-9_-]*")) throw CatalogStore.invalid();
        String name = CatalogStore.requiredText(req.name(), 150);
        UUID id =
                store.db.queryForObject(
                        "insert into tenant(code,name) values(?,?) returning id",
                        UUID.class,
                        code,
                        name);
        store.context(id, user.id());
        var grants =
                req.permissionCodes() == null
                        ? store.db.queryForList(
                                "select code from permission where code<>?",
                                String.class,
                                DownloadController.PERMISSION)
                        : CatalogStore.unique(req.permissionCodes());
        grant(id, grants);
        UUID adminRole =
                store.db.queryForObject(
                        """
                        insert into tenant_role(tenant_id,name,is_admin) values(?,'Administrator',true) returning id
                        """,
                        UUID.class,
                        id);
        String token = invites.issue(id, user.id(), List.of(adminRole));
        var tenant = store.tenant(id);
        platformAudit(user, "tenant.create", code);
        return Map.of("tenant", tenant, "inviteToken", token);
    }

    @PutMapping("/tenants/{id}")
    Map<String, Object> updateTenant(
            @AuthenticationPrincipal CurrentUser user,
            @PathVariable UUID id,
            @RequestBody TenantEdit req) {
        gate.require(user);
        store.lockTenant(id);
        store.context(id, user.id());
        if (req.enabled() == null) throw CatalogStore.invalid();
        String name = CatalogStore.requiredText(req.name(), 150);
        var requested = CatalogStore.unique(req.permissionCodes());
        var current = store.entitled(id);
        for (String code : current) {
            if (!requested.contains(code))
                store.db.update(
                        "delete from tenant_permission where tenant_id=? and permission_code=?",
                        id,
                        code);
        }
        var added = new ArrayList<>(requested);
        added.removeAll(current);
        grant(id, added);
        store.db.update("update tenant set name=?,enabled=? where id=?", name, req.enabled(), id);
        var result = store.tenant(id);
        platformAudit(user, "tenant.update", id.toString());
        return result;
    }

    private void grant(UUID id, List<String> permissions) {
        for (String code : permissions) {
            int inserted =
                    store.db.update(
                            """
                            insert into tenant_permission(tenant_id,permission_code)
                            select ?,code from permission where code=?
                            """,
                            id,
                            code);
            if (inserted != 1) throw CatalogStore.invalid();
        }
    }

    @PostMapping("/tenants/{id}/admin-invitations")
    Map<String, String> adminInvite(
            @AuthenticationPrincipal CurrentUser user, @PathVariable UUID id) {
        gate.require(user);
        store.lockTenant(id);
        store.context(id, user.id());
        if (!store.exists("select 1 from tenant where id=? and enabled", id))
            throw CatalogStore.conflict();
        var role = store.one("select id from tenant_role where tenant_id=? and is_admin", id);
        String token = invites.issue(id, user.id(), List.of((UUID) role.get("id")));
        platformAudit(user, "tenant.admin_invitation", id.toString());
        return Map.of("inviteToken", token);
    }

    @GetMapping("/accounts")
    List<Map<String, Object>> accounts(@AuthenticationPrincipal CurrentUser user) {
        gate.require(user);
        return store.rows(
                "select id,username,display_name,enabled,platform_admin,created_at from account"
                        + " order by username,id");
    }

    @PutMapping("/accounts/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void updateAccount(
            @AuthenticationPrincipal CurrentUser user,
            @PathVariable UUID id,
            @RequestBody Enable req) {
        gate.require(user);
        if (req.enabled() == null) throw CatalogStore.invalid();
        store.lockAdminChanges();
        var account =
                store.one(
                        "select id,enabled,platform_admin from account where id=? for update", id);
        if (req.enabled().equals(account.get("enabled"))) return;
        if (!req.enabled()) {
            if (Boolean.TRUE.equals(account.get("platformAdmin"))
                    && !store.exists(
                            "select 1 from account where enabled and platform_admin and id<>?",
                            id)) {
                throw new ApiException(HttpStatus.CONFLICT, "LAST_ADMIN");
            }
            // The self-membership policy enumerates precisely this target's tenants.
            store.context(null, id);
            var tenantIds =
                    store.db.queryForList(
                            "select tenant_id from membership where account_id=? and enabled",
                            UUID.class,
                            id);
            for (UUID tenantId : tenantIds) {
                store.context(tenantId, user.id());
                store.preserveOtherAdmin(tenantId, id);
            }
        }
        store.db.update(
                "update account set enabled=?,session_version=session_version+1 where id=?",
                req.enabled(),
                id);
        platformAudit(user, req.enabled() ? "account.enable" : "account.disable", id.toString());
    }

    @PostMapping("/accounts/{id}/reset-password")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void resetPassword(
            @AuthenticationPrincipal CurrentUser user,
            @PathVariable UUID id,
            @RequestBody Reset req) {
        gate.require(user);
        if (!IdentityService.validPassword(req.password(), 10))
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_PASSWORD");
        int updated =
                store.db.update(
                        """
                        update account set password_hash=?,must_change_password=true,session_version=session_version+1 where id=?
                        """,
                        encoder.encode(req.password()),
                        id);
        if (updated != 1) throw CatalogStore.missing();
        platformAudit(user, "account.reset_password", id.toString());
    }

    @GetMapping("/audit")
    List<Map<String, Object>> audit(@AuthenticationPrincipal CurrentUser user) {
        gate.require(user);
        return store.auditLog(null);
    }

    private void platformAudit(CurrentUser user, String action, String subject) {
        store.context(null, user.id());
        store.audit(null, user.id(), action, subject);
    }
}
