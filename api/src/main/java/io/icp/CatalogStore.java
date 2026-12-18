package io.icp;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** SQL projections shared by administration and tenant access. */
@Component
class CatalogStore {
    final JdbcTemplate db;

    CatalogStore(JdbcTemplate db) {
        this.db = db;
    }

    List<Map<String, Object>> rows(String sql, Object... args) {
        return db.query(sql, this::mapRow, args);
    }

    Map<String, Object> one(String sql, Object... args) {
        return rows(sql, args).stream().findFirst().orElseThrow(CatalogStore::missing);
    }

    private Map<String, Object> mapRow(ResultSet rs, int row) throws SQLException {
        var result = new LinkedHashMap<String, Object>();
        var meta = rs.getMetaData();
        for (int i = 1; i <= meta.getColumnCount(); i++) {
            String[] parts = meta.getColumnLabel(i).split("_");
            var name = new StringBuilder(parts[0]);
            for (int j = 1; j < parts.length; j++) {
                name.append(Character.toUpperCase(parts[j].charAt(0)))
                        .append(parts[j].substring(1));
            }
            Object value = rs.getObject(i);
            if (value instanceof Array array) value = Arrays.asList((Object[]) array.getArray());
            if (value instanceof Timestamp time) value = time.toInstant();
            result.put(name.toString(), value);
        }
        return result;
    }

    boolean exists(String query, Object... values) {
        return Boolean.TRUE.equals(
                db.queryForObject("select exists (" + query + ")", Boolean.class, values));
    }

    void context(UUID tenantId, UUID accountId) {
        db.queryForObject(
                "select set_config('app.tenant_id', ?, true)",
                String.class,
                tenantId == null ? "" : tenantId.toString());
        db.queryForObject(
                "select set_config('app.account_id', ?, true)", String.class, accountId.toString());
    }

    void lockTenant(UUID tenantId) {
        one("select id from tenant where id=? for update", tenantId);
    }

    // Global account suspension can affect more than one tenant. Serialize this small set
    // of rare writes with membership edits before checking the last administrator invariant.
    void lockAdminChanges() {
        db.query("select pg_advisory_xact_lock(4591021307)", (rs, n) -> true);
    }

    List<String> entitled(UUID tenantId) {
        return db.queryForList(
                "select permission_code from tenant_permission where tenant_id=? order by"
                    + " permission_code",
                String.class,
                tenantId);
    }

    Map<String, Object> tenant(UUID id) {
        var tenant = one("select id,code,name,enabled,created_at from tenant where id=?", id);
        tenant.put("permissionCodes", entitled(id));
        return tenant;
    }

    void audit(UUID tenantId, UUID actor, String action, String subject) {
        db.update(
                "insert into audit_event(tenant_id,actor_id,action,subject) values(?,?,?,?)",
                tenantId,
                actor,
                action,
                subject);
    }

    List<Map<String, Object>> auditLog(UUID tenantId) {
        return rows(
                """
                select e.id,e.actor_id,a.display_name as actor_name,e.action,e.subject,e.created_at
                from audit_event e left join account a on a.id=e.actor_id
                where e.tenant_id is not distinct from ?::uuid order by e.created_at desc,e.id limit 200
                """,
                tenantId);
    }

    boolean activeAdmin(UUID tenantId, UUID accountId) {
        return exists(
                """
                select 1 from membership m join account a on a.id=m.account_id
                join member_role mr using (tenant_id,account_id)
                join tenant_role r on (r.tenant_id,r.id)=(mr.tenant_id,mr.role_id)
                where m.tenant_id=? and m.account_id=? and m.enabled and a.enabled and r.is_admin
                """,
                tenantId,
                accountId);
    }

    void preserveOtherAdmin(UUID tenantId, UUID target) {
        if (activeAdmin(tenantId, target)
                && !exists(
                        """
                        select 1 from membership m join account a on a.id=m.account_id
                        join member_role mr using (tenant_id,account_id)
                        join tenant_role r on (r.tenant_id,r.id)=(mr.tenant_id,mr.role_id)
                        where m.tenant_id=? and m.account_id<>? and m.enabled and a.enabled and r.is_admin
                        """,
                        tenantId,
                        target)) {
            throw new ApiException(HttpStatus.CONFLICT, "LAST_ADMIN");
        }
    }

    static String requiredText(String value, int max) {
        if (value == null || value.isBlank() || value.strip().length() > max) throw invalid();
        return value.strip();
    }

    static String description(String s) {
        if (s == null || s.isBlank()) return "";
        return requiredText(s, 1024);
    }

    static <T> List<T> unique(Collection<T> values) {
        if (values == null
                || values.size() > 1000
                || values.stream().anyMatch(java.util.Objects::isNull)) throw invalid();
        return new ArrayList<>(new LinkedHashSet<>(values));
    }

    static ApiException invalid() {
        return new ApiException(HttpStatus.BAD_REQUEST, "INVALID_REQUEST");
    }

    static ApiException denied() {
        return new ApiException(HttpStatus.FORBIDDEN, "FORBIDDEN");
    }

    static ApiException missing() {
        return new ApiException(HttpStatus.NOT_FOUND, "NOT_FOUND");
    }

    static ApiException conflict() {
        return new ApiException(HttpStatus.CONFLICT, "CONFLICT");
    }
}
