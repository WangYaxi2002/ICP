package io.icp;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/platform")
@Transactional
class CatalogAdmin {
    static final Set<String> SYSTEM_PERMISSIONS =
            Set.of(
                    "icp:member:read",
                    "icp:member:manage",
                    "icp:member:invite",
                    "icp:role:read",
                    "icp:role:manage",
                    "icp:audit:read",
                    DownloadController.PERMISSION,
                    "games:room:play",
                    "weight:journal:use",
                    "ledger:book:read",
                    "ledger:book:write");
    private static final Set<String> ROUTES =
            Set.of("members", "roles", "invites", "audit", "downloads", "games", "ledger");
    private final CatalogStore store;
    private final PlatformGate gate;

    CatalogAdmin(CatalogStore store, PlatformGate gate) {
        this.store = store;
        this.gate = gate;
    }

    record PermissionForm(String code, String nameZh, String nameEn, String description) {}

    record MenuForm(
            UUID parentId,
            String nameZh,
            String nameEn,
            String route,
            String permissionCode,
            Integer sortOrder,
            Boolean enabled) {}

    @GetMapping("/permissions")
    List<Map<String, Object>> permissions(@AuthenticationPrincipal CurrentUser user) {
        gate.require(user);
        return store.rows("select * from permission order by code");
    }

    @PostMapping("/permissions")
    Map<String, Object> createPermission(
            @AuthenticationPrincipal CurrentUser user, @RequestBody PermissionForm req) {
        gate.require(user);
        String code = CatalogStore.requiredText(req.code(), 150);
        if (!code.matches("[a-z][a-z0-9_-]*:[a-z][a-z0-9_-]*:[a-z][a-z0-9_-]*"))
            throw CatalogStore.invalid();
        var result =
                store.one(
                        "insert into permission(code,name_zh,name_en,description) values(?,?,?,?)"
                            + " returning *",
                        code,
                        CatalogStore.requiredText(req.nameZh(), 100),
                        CatalogStore.requiredText(req.nameEn(), 100),
                        CatalogStore.description(req.description()));
        store.audit(null, user.id(), "permission.create", code);
        return result;
    }

    @PutMapping("/permissions/{code}")
    Map<String, Object> editPermission(
            @AuthenticationPrincipal CurrentUser user,
            @PathVariable String code,
            @RequestBody PermissionForm req) {
        gate.require(user);
        var result =
                store.one(
                        "update permission set name_zh=?,name_en=?,description=? where code=?"
                            + " returning *",
                        CatalogStore.requiredText(req.nameZh(), 100),
                        CatalogStore.requiredText(req.nameEn(), 100),
                        CatalogStore.description(req.description()),
                        code);
        store.audit(null, user.id(), "permission.update", code);
        return result;
    }

    @DeleteMapping("/permissions/{code}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void deletePermission(@AuthenticationPrincipal CurrentUser user, @PathVariable String code) {
        gate.require(user);
        if (SYSTEM_PERMISSIONS.contains(code)) throw CatalogStore.conflict();
        if (store.db.update("delete from permission where code=?", code) == 0)
            throw CatalogStore.missing();
        store.audit(null, user.id(), "permission.delete", code);
    }

    @GetMapping("/menus")
    List<Map<String, Object>> menus(@AuthenticationPrincipal CurrentUser user) {
        gate.require(user);
        return store.rows("select * from menu order by sort_order,name_en,id");
    }

    @PostMapping("/menus")
    Map<String, Object> createMenu(
            @AuthenticationPrincipal CurrentUser user, @RequestBody MenuForm req) {
        gate.require(user);
        return saveMenu(user, null, req);
    }

    @PutMapping("/menus/{id}")
    Map<String, Object> editMenu(
            @AuthenticationPrincipal CurrentUser user,
            @PathVariable UUID id,
            @RequestBody MenuForm req) {
        gate.require(user);
        return saveMenu(user, id, req);
    }

    private Map<String, Object> saveMenu(CurrentUser user, UUID id, MenuForm req) {
        // Serialize edits to the tree so simultaneous moves cannot create a cycle.
        store.db.query("select pg_advisory_xact_lock(4591021308)", (rs, n) -> true);
        String route = req.route() == null || req.route().isBlank() ? null : req.route().strip();
        if ("invitations".equals(route)) route = "invites";
        if (route != null && !ROUTES.contains(route)) throw CatalogStore.invalid();
        String permission =
                req.permissionCode() == null || req.permissionCode().isBlank()
                        ? null
                        : req.permissionCode().strip();
        if (route != null && permission == null) throw CatalogStore.invalid();
        if (permission != null
                && !store.exists("select 1 from permission where code=?", permission))
            throw CatalogStore.invalid();
        if (req.parentId() != null
                && !store.exists("select 1 from menu where id=? and route is null", req.parentId()))
            throw CatalogStore.invalid();
        if (id != null
                && req.parentId() != null
                && store.exists(
                        """
                        with recursive ancestors(id,parent_id) as (
                            select id,parent_id from menu where id=?
                            union
                            select m.id,m.parent_id from menu m join ancestors a on m.id=a.parent_id
                        ) select 1 from ancestors where id=?
                        """,
                        req.parentId(),
                        id)) throw CatalogStore.invalid();
        if (id != null && route != null && store.exists("select 1 from menu where parent_id=?", id))
            throw CatalogStore.conflict();
        String zh = CatalogStore.requiredText(req.nameZh(), 100),
                en = CatalogStore.requiredText(req.nameEn(), 100);
        int order = req.sortOrder() == null ? 0 : req.sortOrder();
        boolean enabled = req.enabled() == null || req.enabled();
        String fields = "parent_id,name_zh,name_en,route,permission_code,sort_order,enabled";
        Map<String, Object> result;
        if (id == null) {
            result =
                    store.one(
                            "insert into menu(" + fields + ") values(?,?,?,?,?,?,?) returning *",
                            req.parentId(),
                            zh,
                            en,
                            route,
                            permission,
                            order,
                            enabled);
        } else {
            result =
                    store.one(
                            "update menu set ("
                                    + fields
                                    + ")=(?,?,?,?,?,?,?) where id=? returning *",
                            req.parentId(),
                            zh,
                            en,
                            route,
                            permission,
                            order,
                            enabled,
                            id);
        }
        store.audit(
                null,
                user.id(),
                id == null ? "menu.create" : "menu.update",
                result.get("id").toString());
        return result;
    }

    @DeleteMapping("/menus/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void deleteMenu(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID id) {
        gate.require(user);
        if (store.db.update("delete from menu where id=?", id) == 0) throw CatalogStore.missing();
        store.audit(null, user.id(), "menu.delete", id.toString());
    }
}
