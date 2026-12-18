package io.icp;

import org.springframework.jdbc.core.JdbcTemplate;

import java.util.UUID;

final class DbScope {
    private DbScope() {}

    static void account(JdbcTemplate db, UUID accountId) {
        db.queryForObject(
                "SELECT set_config('app.account_id', ?, true)", String.class, accountId.toString());
    }

    static void tenant(JdbcTemplate db, UUID tenantId) {
        db.queryForObject(
                "SELECT set_config('app.tenant_id', ?, true)", String.class, tenantId.toString());
    }

    static void audit(JdbcTemplate db, UUID tenantId, UUID actor, String action, String subject) {
        db.update(
                "INSERT INTO audit_event (tenant_id, actor_id, action, subject) VALUES (?, ?, ?,"
                    + " ?)",
                tenantId,
                actor,
                action,
                subject);
    }
}
