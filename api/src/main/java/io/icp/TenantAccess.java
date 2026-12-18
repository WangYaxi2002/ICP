package io.icp;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

@Service
public class TenantAccess {
    private static final List<String> BUILTIN_MEMBER_ADMIN =
            List.of("icp:member:read", "icp:member:manage", "icp:member:invite");
    private final CatalogStore store;

    private final MemberApps apps;

    TenantAccess(CatalogStore store, MemberApps apps) {
        this.apps = apps;
        this.store = store;
    }

    public record Access(
            Map<String, Object> tenant,
            List<Map<String, Object>> roles,
            List<String> permissions,
            List<Map<String, Object>> menus) {}

    void identify(UUID tenantId, CurrentUser user) {
        if (user == null || !tenantId.equals(user.activeTenantId())) throw CatalogStore.denied();
        identify(tenantId, user.id());
    }

    private void identify(UUID tenantId, UUID accountId) {
        store.context(tenantId, accountId);
        if (!store.exists(
                """
                select 1 from membership m join tenant t on t.id=m.tenant_id join account a on a.id=m.account_id
                where m.tenant_id=? and m.account_id=? and m.enabled and t.enabled and a.enabled
                """,
                tenantId,
                accountId)) throw CatalogStore.denied();
    }

    List<String> permissions(UUID tenantId, UUID accountId) {
        return withAdminBasics(tenantId, accountId, apps.permissions(tenantId, accountId));
    }

    private List<String> withAdminBasics(UUID tenant, UUID account, List<String> granted) {
        if (granted.containsAll(BUILTIN_MEMBER_ADMIN) || !store.activeAdmin(tenant, account))
            return granted;
        var result = new TreeSet<>(granted);
        result.addAll(BUILTIN_MEMBER_ADMIN);
        return List.copyOf(result);
    }

    @Transactional(readOnly = true)
    public Set<String> launcherPermissions(CurrentUser user) {
        UUID current = user.activeTenantId();
        store.context(current, user.id());
        if (current != null) {
            if (!store.exists(
                    """
                    SELECT 1 FROM membership m JOIN account a ON a.id=m.account_id JOIN tenant t ON t.id=m.tenant_id
                    WHERE m.tenant_id=? AND m.account_id=? AND m.enabled AND a.enabled AND t.enabled
                    """,
                    current,
                    user.id())) return Set.of();
            return apps.appPermissions(current, user.id());
        }
        record Membership(UUID tenant, boolean usable) {}
        var memberships =
                store.db.query(
                        """
                        SELECT m.tenant_id,m.enabled AND t.enabled AND a.enabled FROM membership m
                        JOIN tenant t ON t.id=m.tenant_id JOIN account a ON a.id=m.account_id WHERE m.account_id=?
                        """,
                        (rs, n) -> new Membership(rs.getObject(1, UUID.class), rs.getBoolean(2)),
                        user.id());
        var grants = new LinkedHashSet<String>();
        try {
            for (var m : memberships)
                if (m.usable()) {
                    DbScope.tenant(store.db, m.tenant());
                    grants.addAll(apps.appPermissions(m.tenant(), user.id()));
                    if (grants.containsAll(MemberApps.CODES)) break;
                }
        } finally {
            store.context(null, user.id());
        }
        if (store.exists(
                "SELECT 1 FROM account WHERE id=? AND platform_admin AND enabled", user.id())) {
            // An ordinary account awaiting invitation acceptance has no app grants yet.
            if (memberships.isEmpty()) grants.add(MemberApps.WEIGHT);
            grants.add("games:room:play");
            grants.add("ledger:book:read");
        }
        return grants;
    }

    @Transactional(readOnly = true)
    public void requireWeight(CurrentUser user) {
        if (!launcherPermissions(user).contains(MemberApps.WEIGHT)) throw CatalogStore.denied();
    }

    void require(UUID tenantId, CurrentUser user, String... accepted) {
        identify(tenantId, user);
        var granted = permissions(tenantId, user.id());
        for (String code : accepted) if (granted.contains(code)) return;
        throw CatalogStore.denied();
    }

    static final String ROLE_PROJECTION =
            """
            select r.id,r.name,r.description,r.is_admin,
                   case when r.is_admin then array(select permission_code from tenant_permission
                        where tenant_id=r.tenant_id union select code from permission
                        where code in ('icp:member:read','icp:member:manage','icp:member:invite') order by 1)
                   else array(select permission_code from role_permission
                        where tenant_id=r.tenant_id and role_id=r.id order by 1) end as permission_codes
            from tenant_role r
            """;

    @Transactional
    public Access access(UUID tenantId, UUID accountId) {
        identify(tenantId, accountId);
        var permissions =
                withAdminBasics(tenantId, accountId, apps.visiblePermissions(tenantId, accountId));
        var roles =
                store.rows(
                        ROLE_PROJECTION
                                + """
                                 where r.tenant_id=? and exists(select 1 from member_role mr where mr.tenant_id=r.tenant_id
                                    and mr.role_id=r.id and mr.account_id=?) order by r.is_admin desc,r.name
                                """,
                        tenantId,
                        accountId);
        var menus =
                store.rows(
                        """
                        with recursive reachable as (
                            select * from menu m where parent_id is null and enabled
                              and (permission_code is null or permission_code=any(string_to_array(?,',')))
                            union all
                            select m.* from menu m join reachable p on p.id=m.parent_id where m.enabled
                              and (m.permission_code is null or m.permission_code=any(string_to_array(?,',')))
                        ), visible as (
                            select * from reachable where route is not null
                            union
                            select p.* from reachable p join visible v on v.parent_id=p.id
                        )
                        select id,parent_id,name_zh,name_en,route,permission_code,sort_order,enabled from visible
                        order by sort_order,name_en,id
                        """,
                        String.join(",", permissions),
                        String.join(",", permissions));
        return new Access(store.tenant(tenantId), roles, permissions, menus);
    }
}
