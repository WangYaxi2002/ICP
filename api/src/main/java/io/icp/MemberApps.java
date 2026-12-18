package io.icp;

import org.springframework.stereotype.Service;

import java.util.*;

@Service
class MemberApps {
    static final String WEIGHT = "weight:journal:use";
    static final Set<String> CODES =
            Set.of("games:room:play", WEIGHT, "ledger:book:read", "ledger:book:write");
    private static final String APP_CODES =
            "('games:room:play','weight:journal:use','ledger:book:read','ledger:book:write')";
    private final CatalogStore store;

    MemberApps(CatalogStore store) {
        this.store = store;
    }

    // Every projected permission originates in the enterprise's current entitlement set.
    // An explicit member choice only replaces app permissions, leaving administrative roles intact.
    private static final String EFFECTIVE =
            """
            SELECT m.account_id,tp.permission_code FROM membership m
            JOIN tenant_permission tp ON tp.tenant_id=m.tenant_id
            WHERE m.tenant_id=? AND CASE
              WHEN m.app_permissions_explicit AND tp.permission_code IN %s
                THEN EXISTS(SELECT 1 FROM member_app_permission assigned
                            WHERE (assigned.tenant_id,assigned.account_id,assigned.permission_code)
                                  =(m.tenant_id,m.account_id,tp.permission_code))
              WHEN tp.permission_code='weight:journal:use' THEN true
              ELSE EXISTS(SELECT 1 FROM member_role mr JOIN tenant_role r
                          ON (r.tenant_id,r.id)=(mr.tenant_id,mr.role_id)
                          LEFT JOIN role_permission rp ON (rp.tenant_id,rp.role_id)=(r.tenant_id,r.id)
                                                      AND rp.permission_code=tp.permission_code
                          WHERE (mr.tenant_id,mr.account_id)=(m.tenant_id,m.account_id)
                            AND (r.is_admin OR rp.permission_code IS NOT NULL))
            END
            """
                    .formatted(APP_CODES);
    private static final String ENABLED_APP =
            """
            EXISTS(SELECT 1 FROM platform_app_catalog app WHERE app.code=split_part(tp.permission_code,':',1)
                         AND app.parent_code IS NULL AND app.enabled)
            """;

    List<String> permissions(UUID tenant, UUID member) {
        return store.db.query(
                EFFECTIVE + " AND m.account_id=? ORDER BY tp.permission_code",
                (rs, n) -> rs.getString(2),
                tenant,
                member);
    }

    List<String> visiblePermissions(UUID tenant, UUID member) {
        return store.db.query(
                EFFECTIVE
                        + " AND m.account_id=? AND (tp.permission_code NOT IN "
                        + APP_CODES
                        + " OR "
                        + ENABLED_APP
                        + ") ORDER BY tp.permission_code",
                (rs, n) -> rs.getString(2),
                tenant,
                member);
    }

    Set<String> appPermissions(UUID tenant, UUID member) {
        return new LinkedHashSet<>(
                store.db.query(
                        EFFECTIVE + " AND m.account_id=? AND tp.permission_code IN " + APP_CODES,
                        (rs, n) -> rs.getString(2),
                        tenant,
                        member));
    }

    Map<UUID, List<String>> visibleMemberApps(UUID tenant) {
        Map<UUID, List<String>> result = new HashMap<>();
        store.db.query(
                EFFECTIVE
                        + " AND tp.permission_code IN "
                        + APP_CODES
                        + " AND "
                        + ENABLED_APP
                        + " ORDER BY tp.permission_code",
                (org.springframework.jdbc.core.RowCallbackHandler)
                        rs ->
                                result.computeIfAbsent(
                                                rs.getObject(1, UUID.class),
                                                key -> new ArrayList<>())
                                        .add(rs.getString(2)),
                tenant);
        return result;
    }

    record Permission(String code, String nameZh, String nameEn) {}

    record AppOption(String appCode, String nameZh, String nameEn, List<Permission> permissions) {}

    List<AppOption> options(UUID tenant) {
        return store.db.query(
                """
                SELECT a.code,a.name_zh,a.name_en,p.code,p.name_zh,p.name_en
                  FROM tenant_permission tp JOIN permission p ON p.code=tp.permission_code
                  JOIN platform_app_catalog a ON a.code=split_part(p.code,':',1) AND a.parent_code IS NULL
                 WHERE tp.tenant_id=? AND a.enabled AND p.code IN %s
                   AND (p.code<>'ledger:book:write' OR EXISTS(
                       SELECT 1 FROM tenant_permission base WHERE base.tenant_id=tp.tenant_id
                       AND base.permission_code='ledger:book:read'))
                 ORDER BY a.sort_order,a.code,p.code
                """
                        .formatted(APP_CODES),
                rs -> {
                    Map<String, AppOption> options = new LinkedHashMap<>();
                    while (rs.next()) {
                        String code = rs.getString(1);
                        AppOption option = options.get(code);
                        if (option == null) {
                            option =
                                    new AppOption(
                                            code,
                                            rs.getString(2),
                                            rs.getString(3),
                                            new ArrayList<>());
                            options.put(code, option);
                        }
                        option.permissions()
                                .add(
                                        new Permission(
                                                rs.getString(4), rs.getString(5), rs.getString(6)));
                    }
                    return List.copyOf(options.values());
                },
                tenant);
    }

    void assign(UUID tenant, UUID member, List<String> requested, List<String> expectedVisible) {
        var wanted = CatalogStore.unique(requested);
        if (wanted.contains("ledger:book:write") && !wanted.contains("ledger:book:read"))
            throw CatalogStore.invalid();

        // Read availability and existing grants together. A platform toggle must not turn an
        // unseen, retained grant into a selectable grant midway through this replacement.
        record Grant(String code, boolean enabled, boolean held) {}
        var grants =
                store.db.query(
                        "WITH held AS ("
                                + EFFECTIVE
                                + " AND m.account_id=? AND tp.permission_code IN "
                                + APP_CODES
                                + ") "
                                + """
                                SELECT tp.permission_code,a.enabled,held.permission_code IS NOT NULL FROM tenant_permission tp
                                JOIN platform_app_catalog a ON a.code=split_part(tp.permission_code,':',1) AND a.parent_code IS NULL
                                LEFT JOIN held ON held.permission_code=tp.permission_code
                                WHERE tp.tenant_id=? AND tp.permission_code IN
                                """
                                + APP_CODES,
                        (rs, n) -> new Grant(rs.getString(1), rs.getBoolean(2), rs.getBoolean(3)),
                        tenant,
                        member,
                        tenant);
        Set<String> manageable = new HashSet<>();
        Set<String> held = new LinkedHashSet<>();
        Set<String> visible = new HashSet<>();
        for (var grant : grants) {
            if (grant.enabled()) manageable.add(grant.code());
            if (grant.held()) {
                held.add(grant.code());
                if (grant.enabled()) visible.add(grant.code());
            }
        }
        if (expectedVisible != null && !visible.equals(Set.copyOf(expectedVisible)))
            throw TenantAdmin.memberChanged();
        if (!manageable.contains("ledger:book:read")) manageable.remove("ledger:book:write");
        if (!manageable.containsAll(wanted)) throw CatalogStore.denied();
        Set<String> next = new LinkedHashSet<>(held);
        next.removeAll(manageable);
        next.addAll(wanted);
        store.db.update(
                "UPDATE membership SET app_permissions_explicit=true WHERE tenant_id=? AND"
                        + " account_id=?",
                tenant,
                member);
        store.db.update(
                "DELETE FROM member_app_permission WHERE tenant_id=? AND account_id=?",
                tenant,
                member);
        for (String permission : next)
            store.db.update(
                    "INSERT INTO member_app_permission(tenant_id,account_id,permission_code)"
                            + " VALUES(?,?,?)",
                    tenant,
                    member,
                    permission);
    }
}
