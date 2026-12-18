package io.icp;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/tenants/{tenantId}")
@Transactional
class TenantAdmin {
    private static final String MEMBERS = "icp:member:read";
    private static final String MANAGE_MEMBERS = "icp:member:manage";
    private static final String INVITE = "icp:member:invite";
    private static final String ROLES = "icp:role:read";
    private static final String MANAGE_ROLES = "icp:role:manage";
    private final CatalogStore store;
    private final TenantAccess access;
    private final InviteService invites;

    private final MemberApps apps;
    private final IdentityService identities;

    TenantAdmin(
            CatalogStore store,
            TenantAccess access,
            InviteService invites,
            MemberApps apps,
            IdentityService identities) {
        this.apps = apps;
        this.identities = identities;
        this.store = store;
        this.access = access;
        this.invites = invites;
    }

    record ExpectedMember(
            Boolean enabled,
            List<UUID> roleIds,
            Boolean appsExplicit,
            List<String> appPermissionCodes) {}

    record MemberForm(
            Boolean enabled,
            List<UUID> roleIds,
            List<String> appPermissionCodes,
            ExpectedMember expected) {}

    record NewMember(
            String username,
            String displayName,
            String temporaryPassword,
            List<UUID> roleIds,
            List<String> appPermissionCodes) {}

    private void requireAdmin(UUID tenantId, CurrentUser user) {
        if (!store.activeAdmin(tenantId, user.id())) throw CatalogStore.denied();
    }

    @GetMapping("/member-app-options")
    List<MemberApps.AppOption> memberApps(
            @PathVariable UUID tenantId, @AuthenticationPrincipal CurrentUser user) {
        access.require(tenantId, user, MANAGE_MEMBERS);
        requireAdmin(tenantId, user);
        return apps.options(tenantId);
    }

    @PostMapping("/members")
    @ResponseStatus(HttpStatus.CREATED)
    IdentityService.CreatedAccount createMember(
            @PathVariable UUID tenantId,
            @AuthenticationPrincipal CurrentUser user,
            @RequestBody NewMember req) {
        access.identify(tenantId, user);
        store.lockAdminChanges();
        write(tenantId, user, MANAGE_MEMBERS);
        requireAdmin(tenantId, user);
        var roles = CatalogStore.unique(req.roleIds());
        checkRoleIds(tenantId, roles, delegation(tenantId, user));
        var account =
                identities.createLocalAccount(
                        req.username(), req.displayName(), req.temporaryPassword(), true);
        store.db.update(
                "INSERT INTO membership(tenant_id,account_id,app_permissions_explicit)"
                        + " VALUES(?,?,true)",
                tenantId,
                account.accountId());
        for (UUID role : roles)
            store.db.update(
                    "INSERT INTO member_role(tenant_id,account_id,role_id) VALUES(?,?,?)",
                    tenantId,
                    account.accountId(),
                    role);
        apps.assign(tenantId, account.accountId(), req.appPermissionCodes(), null);
        store.audit(tenantId, user.id(), "member.create", account.accountId().toString());
        return account;
    }

    record RoleForm(String name, String description, List<String> permissionCodes) {}

    record InviteForm(List<UUID> roleIds) {}

    private void write(UUID id, CurrentUser user, String permission) {
        access.identify(id, user);
        store.lockTenant(id);
        access.require(id, user, permission);
    }

    private List<Map<String, Object>> roles(UUID id) {
        return store.rows(
                TenantAccess.ROLE_PROJECTION
                        + " where r.tenant_id=? order by r.is_admin desc,r.name,r.id",
                id);
    }

    private record Delegation(boolean admin, List<String> permissions) {
        boolean permits(Map<String, Object> role) {
            return admin
                    || (!Boolean.TRUE.equals(role.get("isAdmin"))
                            && permissions.containsAll((List<?>) role.get("permissionCodes")));
        }
    }

    private Delegation delegation(UUID tenantId, CurrentUser user) {
        return new Delegation(
                store.activeAdmin(tenantId, user.id()), access.permissions(tenantId, user.id()));
    }

    private void checkRoleIds(UUID id, List<UUID> roleIds, Delegation delegation) {
        if (roleIds.isEmpty()) return;
        var allowed = roles(id).stream().filter(delegation::permits).map(r -> r.get("id")).toList();
        if (!allowed.containsAll(roleIds)) throw CatalogStore.denied();
    }

    @GetMapping("/access")
    TenantAccess.Access access(
            @PathVariable UUID tenantId, @AuthenticationPrincipal CurrentUser user) {
        if (!tenantId.equals(user.activeTenantId())) throw CatalogStore.denied();
        return access.access(tenantId, user.id());
    }

    @GetMapping("/permissions")
    List<Map<String, Object>> permissions(
            @PathVariable UUID tenantId, @AuthenticationPrincipal CurrentUser user) {
        access.require(tenantId, user, ROLES, MANAGE_ROLES);
        return store.rows(
                """
                select p.* from permission p join tenant_permission tp on tp.permission_code=p.code
                where tp.tenant_id=? order by p.code
                """,
                tenantId);
    }

    @GetMapping("/role-options")
    List<Map<String, Object>> roleOptions(
            @PathVariable UUID tenantId, @AuthenticationPrincipal CurrentUser user) {
        access.require(tenantId, user, MEMBERS, MANAGE_MEMBERS, INVITE, ROLES, MANAGE_ROLES);
        var delegation = delegation(tenantId, user);
        return roles(tenantId).stream()
                .filter(delegation::permits)
                .map(TenantAdmin::roleLabel)
                .toList();
    }

    private static Map<String, Object> roleLabel(Map<String, Object> role) {
        return Map.of(
                "id", role.get("id"), "name", role.get("name"), "isAdmin", role.get("isAdmin"));
    }

    @GetMapping("/members")
    List<Map<String, Object>> members(
            @PathVariable UUID tenantId, @AuthenticationPrincipal CurrentUser user) {
        access.require(tenantId, user, MEMBERS, MANAGE_MEMBERS);
        var roles = roles(tenantId);
        var members =
                store.rows(
                        """
                        select m.account_id,a.username,a.display_name,m.enabled,m.created_at,m.app_permissions_explicit as apps_explicit,
                            array(select mr.role_id from member_role mr where mr.tenant_id=m.tenant_id
                            and mr.account_id=m.account_id order by mr.role_id) as role_ids
                        from membership m join account a on a.id=m.account_id where m.tenant_id=?
                        order by a.username,m.account_id
                        """,
                        tenantId);
        var applications = apps.visibleMemberApps(tenantId);
        for (var member : members) {
            member.put(
                    "appPermissionCodes",
                    applications.getOrDefault((UUID) member.get("accountId"), List.of()));
            List<?> ids = (List<?>) member.get("roleIds");
            member.put(
                    "roles",
                    roles.stream()
                            .filter(r -> ids.contains(r.get("id")))
                            .map(TenantAdmin::roleLabel)
                            .toList());
        }
        return members;
    }

    @PutMapping("/members/{accountId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void editMember(
            @PathVariable UUID tenantId,
            @PathVariable UUID accountId,
            @AuthenticationPrincipal CurrentUser user,
            @RequestBody MemberForm req) {
        if (req.enabled() == null && req.roleIds() == null && req.appPermissionCodes() == null)
            throw CatalogStore.invalid();
        access.identify(tenantId, user);
        store.lockAdminChanges();
        write(tenantId, user, MANAGE_MEMBERS);
        var delegation = delegation(tenantId, user);
        var member =
                store.one(
                        "select enabled,app_permissions_explicit as apps_explicit from membership"
                                + " where tenant_id=? and account_id=?",
                        tenantId,
                        accountId);
        var previous =
                store.db.queryForList(
                        "select role_id from member_role where tenant_id=? and account_id=?",
                        UUID.class,
                        tenantId,
                        accountId);
        var wanted = req.roleIds() == null ? previous : CatalogStore.unique(req.roleIds());
        var affected = new ArrayList<>(previous);
        affected.addAll(wanted);
        checkRoleIds(tenantId, affected, delegation);
        if (!delegation.admin()
                && !delegation.permissions().containsAll(access.permissions(tenantId, accountId)))
            throw CatalogStore.denied();
        if (req.appPermissionCodes() != null) requireAdmin(tenantId, user);
        var expected = req.expected();
        if (expected != null) {
            if (req.enabled() != null && !Objects.equals(member.get("enabled"), expected.enabled()))
                throw memberChanged();
            if (req.roleIds() != null
                    && !Set.copyOf(previous)
                            .equals(Set.copyOf(CatalogStore.unique(expected.roleIds()))))
                throw memberChanged();
            if (req.appPermissionCodes() != null
                    && !Objects.equals(member.get("appsExplicit"), expected.appsExplicit()))
                throw memberChanged();
        }
        boolean enabled = req.enabled() == null ? (boolean) member.get("enabled") : req.enabled();
        var adminRole =
                store.db.queryForObject(
                        "select id from tenant_role where tenant_id=? and is_admin",
                        UUID.class,
                        tenantId);
        if (!enabled || !wanted.contains(adminRole)) store.preserveOtherAdmin(tenantId, accountId);
        if (req.appPermissionCodes() != null)
            apps.assign(
                    tenantId,
                    accountId,
                    req.appPermissionCodes(),
                    expected == null ? null : CatalogStore.unique(expected.appPermissionCodes()));
        if (req.enabled() != null)
            store.db.update(
                    "update membership set enabled=? where account_id=? and tenant_id=?",
                    enabled,
                    accountId,
                    tenantId);
        if (req.roleIds() != null) {
            store.db.update(
                    "delete from member_role where tenant_id=? and account_id=?",
                    tenantId,
                    accountId);
            for (UUID role : wanted)
                store.db.update(
                        "insert into member_role(tenant_id,account_id,role_id) values(?,?,?)",
                        tenantId,
                        accountId,
                        role);
        }
        store.audit(tenantId, user.id(), "member.update", accountId.toString());
    }

    static ApiException memberChanged() {
        return new ApiException(HttpStatus.CONFLICT, "MEMBER_CHANGED");
    }

    @GetMapping("/roles")
    List<Map<String, Object>> getRoles(
            @PathVariable UUID tenantId, @AuthenticationPrincipal CurrentUser user) {
        access.require(tenantId, user, ROLES, MANAGE_ROLES);
        return roles(tenantId);
    }

    @PostMapping("/roles")
    Map<String, Object> createRole(
            @PathVariable UUID tenantId,
            @AuthenticationPrincipal CurrentUser user,
            @RequestBody RoleForm req) {
        return saveRole(tenantId, null, user, req);
    }

    @PutMapping("/roles/{roleId}")
    Map<String, Object> editRole(
            @PathVariable UUID tenantId,
            @PathVariable UUID roleId,
            @AuthenticationPrincipal CurrentUser user,
            @RequestBody RoleForm req) {
        return saveRole(tenantId, roleId, user, req);
    }

    private Map<String, Object> saveRole(
            UUID tenantId, UUID roleId, CurrentUser user, RoleForm req) {
        write(tenantId, user, MANAGE_ROLES);
        var permissions = CatalogStore.unique(req.permissionCodes());
        var delegation = delegation(tenantId, user);
        if (!delegation.permissions().containsAll(permissions)
                || !store.entitled(tenantId).containsAll(permissions)) throw CatalogStore.denied();
        String name = CatalogStore.requiredText(req.name(), 100);
        String description = CatalogStore.description(req.description());
        boolean creating = roleId == null;
        if (creating) {
            roleId =
                    store.db.queryForObject(
                            "insert into tenant_role(tenant_id,name,description) values(?,?,?)"
                                    + " returning id",
                            UUID.class,
                            tenantId,
                            name,
                            description);
        } else {
            checkEditableRole(tenantId, roleId, delegation);
            store.db.update(
                    "update tenant_role set name=?,description=? where tenant_id=? and id=?",
                    name,
                    description,
                    tenantId,
                    roleId);
            store.db.update(
                    "delete from role_permission where tenant_id=? and role_id=?",
                    tenantId,
                    roleId);
        }
        for (String permission : permissions) {
            store.db.update(
                    "insert into role_permission(tenant_id,role_id,permission_code) values(?,?,?)",
                    tenantId,
                    roleId,
                    permission);
        }
        store.audit(
                tenantId, user.id(), creating ? "role.create" : "role.update", roleId.toString());
        return store.one(
                TenantAccess.ROLE_PROJECTION + " where r.tenant_id=? and r.id=?", tenantId, roleId);
    }

    private void checkEditableRole(UUID tenantId, UUID roleId, Delegation delegation) {
        var role =
                store.one(
                        TenantAccess.ROLE_PROJECTION + " where r.tenant_id=? and r.id=?",
                        tenantId,
                        roleId);
        if (Boolean.TRUE.equals(role.get("isAdmin"))) throw CatalogStore.conflict();
        if (!delegation.permits(role)) throw CatalogStore.denied();
    }

    @DeleteMapping("/roles/{roleId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void deleteRole(
            @PathVariable UUID tenantId,
            @PathVariable UUID roleId,
            @AuthenticationPrincipal CurrentUser user) {
        write(tenantId, user, MANAGE_ROLES);
        checkEditableRole(tenantId, roleId, delegation(tenantId, user));
        boolean inUse =
                store.exists(
                                "select 1 from member_role where tenant_id=? and role_id=?",
                                tenantId,
                                roleId)
                        || store.exists(
                                """
                                select 1 from invitation_role ir join invitation i on (i.tenant_id,i.id)=(ir.tenant_id,ir.invitation_id)
                                where ir.tenant_id=? and ir.role_id=? and i.used_at is null and i.revoked_at is null
                                and i.expires_at>clock_timestamp()
                                """,
                                tenantId,
                                roleId);
        if (inUse) throw CatalogStore.conflict();
        store.db.update("delete from tenant_role where tenant_id=? and id=?", tenantId, roleId);
        store.audit(tenantId, user.id(), "role.delete", roleId.toString());
    }

    @GetMapping("/invitations")
    List<Map<String, Object>> invitations(
            @PathVariable UUID tenantId, @AuthenticationPrincipal CurrentUser user) {
        access.require(tenantId, user, INVITE);
        return store.rows(
                """
                select i.id,i.created_by,i.created_at,i.expires_at,i.used_at,i.revoked_at,
                array(select ir.role_id from invitation_role ir where ir.invitation_id=i.id and ir.tenant_id=i.tenant_id
                    order by ir.role_id) as role_ids,
                case when i.used_at is not null then 'USED' when i.revoked_at is not null then 'REVOKED'
                    when i.expires_at<=clock_timestamp() then 'EXPIRED' else 'PENDING' end as status
                from invitation i where i.tenant_id=? order by i.created_at desc,i.id
                """,
                tenantId);
    }

    @PostMapping("/invitations")
    Map<String, String> invite(
            @PathVariable UUID tenantId,
            @AuthenticationPrincipal CurrentUser user,
            @RequestBody InviteForm req) {
        write(tenantId, user, INVITE);
        var ids = CatalogStore.unique(req.roleIds());
        checkRoleIds(tenantId, ids, delegation(tenantId, user));
        return Map.of("inviteToken", invites.issue(tenantId, user.id(), ids));
    }

    @DeleteMapping("/invitations/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void revoke(
            @PathVariable UUID tenantId,
            @PathVariable UUID id,
            @AuthenticationPrincipal CurrentUser user) {
        write(tenantId, user, INVITE);
        var existing =
                store.one(
                        "select id,used_at,revoked_at from invitation where tenant_id=? and id=?"
                                + " for update",
                        tenantId,
                        id);
        var ids =
                store.db.queryForList(
                        "select role_id from invitation_role where tenant_id=? and invitation_id=?",
                        UUID.class,
                        tenantId,
                        id);
        checkRoleIds(tenantId, ids, delegation(tenantId, user));
        if (existing.get("usedAt") != null) throw CatalogStore.conflict();
        if (existing.get("revokedAt") != null) return;
        store.db.update(
                "update invitation set revoked_at=clock_timestamp() where tenant_id=? and id=?",
                tenantId,
                id);
        store.audit(tenantId, user.id(), "invitation.revoke", id.toString());
    }

    @GetMapping("/audit")
    List<Map<String, Object>> audit(
            @PathVariable UUID tenantId, @AuthenticationPrincipal CurrentUser user) {
        access.require(tenantId, user, "icp:audit:read");
        return store.auditLog(tenantId);
    }
}
