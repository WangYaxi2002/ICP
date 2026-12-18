package io.icp;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/tenants/{tenantId}/ledger/entries")
@Transactional
class LedgerEntries {
    private final LedgerGate gate;
    private final JdbcTemplate db;
    private static final String FIELDS =
            "id,type,entry_date,amount,account_id,to_account_id,category_id,project_id,note,created_by,updated_by,created_at,updated_at";

    LedgerEntries(LedgerGate gate, JdbcTemplate db) {
        this.gate = gate;
        this.db = db;
    }

    record Form(
            String type,
            LocalDate date,
            BigDecimal amount,
            UUID accountId,
            UUID toAccountId,
            UUID categoryId,
            UUID projectId,
            String note,
            Instant expectedUpdatedAt) {
        Form validated() {
            BigDecimal value = LedgerValues.money(amount);
            if (value.signum() <= 0 || accountId == null) throw CatalogStore.invalid();
            if ("TRANSFER".equals(type)) {
                if (toAccountId == null || toAccountId.equals(accountId) || categoryId != null)
                    throw CatalogStore.invalid();
            } else {
                LedgerDirectory.categoryType(type);
                if (toAccountId != null) throw CatalogStore.invalid();
            }
            return new Form(
                    type,
                    LedgerValues.date(date),
                    value,
                    accountId,
                    toAccountId,
                    categoryId,
                    projectId,
                    LedgerValues.note(note),
                    expectedUpdatedAt);
        }
    }

    record Entry(
            UUID id,
            String type,
            LocalDate date,
            BigDecimal amount,
            UUID accountId,
            UUID toAccountId,
            UUID categoryId,
            UUID projectId,
            String note,
            UUID createdBy,
            UUID updatedBy,
            Instant createdAt,
            Instant updatedAt) {
        static Entry row(ResultSet rs, int n) throws SQLException {
            return new Entry(
                    rs.getObject("id", UUID.class),
                    rs.getString("type"),
                    rs.getObject("entry_date", LocalDate.class),
                    rs.getBigDecimal("amount"),
                    rs.getObject("account_id", UUID.class),
                    rs.getObject("to_account_id", UUID.class),
                    rs.getObject("category_id", UUID.class),
                    rs.getObject("project_id", UUID.class),
                    rs.getString("note"),
                    rs.getObject("created_by", UUID.class),
                    rs.getObject("updated_by", UUID.class),
                    rs.getTimestamp("created_at").toInstant(),
                    rs.getTimestamp("updated_at").toInstant());
        }

        boolean matches(Form form, UUID actor) {
            return actor.equals(createdBy)
                    && type.equals(form.type)
                    && date.equals(form.date)
                    && amount.compareTo(form.amount) == 0
                    && accountId.equals(form.accountId)
                    && Objects.equals(toAccountId, form.toAccountId)
                    && Objects.equals(categoryId, form.categoryId)
                    && Objects.equals(projectId, form.projectId)
                    && note.equals(form.note);
        }
    }

    @GetMapping("/{id}")
    Entry get(
            @PathVariable UUID tenantId,
            @PathVariable UUID id,
            @AuthenticationPrincipal CurrentUser user) {
        gate.read(tenantId, user);
        return lookup(tenantId, id, false).stream().findFirst().orElseThrow(CatalogStore::missing);
    }

    @PostMapping
    Entry add(
            @PathVariable UUID tenantId,
            @AuthenticationPrincipal CurrentUser user,
            @RequestBody Form body,
            @RequestHeader(name = "Idempotency-Key", required = false) UUID key) {
        gate.write(tenantId, user);
        Form form = body.validated();
        UUID id = key == null ? UUID.randomUUID() : key;
        if (key != null) {
            var existing = lookup(tenantId, id, true);
            if (!existing.isEmpty()) return replay(existing, form, user.id());
        }
        checkReferences(tenantId, form, null);
        var created =
                db.query(
                        """
                        INSERT INTO ledger_entry
                            (id,tenant_id,type,entry_date,amount,account_id,to_account_id,category_id,project_id,note,created_by,updated_by)
                        VALUES (?,?,?,?,?,?,?,?,?,?,?,?) ON CONFLICT (id) DO NOTHING RETURNING
                        """
                                + FIELDS,
                        Entry::row,
                        id,
                        tenantId,
                        form.type,
                        form.date,
                        form.amount,
                        form.accountId,
                        form.toAccountId,
                        form.categoryId,
                        form.projectId,
                        form.note,
                        user.id(),
                        user.id());
        if (created.isEmpty()) return replay(lookup(tenantId, id, true), form, user.id());
        DbScope.audit(db, tenantId, user.id(), "ledger.entry.create", id.toString());
        return created.getFirst();
    }

    private static Entry replay(List<Entry> existing, Form form, UUID actor) {
        if (existing.isEmpty() || !existing.getFirst().matches(form, actor))
            throw CatalogStore.conflict();
        return existing.getFirst();
    }

    @PutMapping("/{id}")
    Entry edit(
            @PathVariable UUID tenantId,
            @PathVariable UUID id,
            @AuthenticationPrincipal CurrentUser user,
            @RequestBody Form body) {
        gate.write(tenantId, user);
        Form form = body.validated();
        Entry previous = locked(tenantId, id, form.expectedUpdatedAt);
        checkReferences(tenantId, form, previous);
        Entry result =
                db.queryForObject(
                        """
                        UPDATE ledger_entry SET type=?,entry_date=?,amount=?,account_id=?,to_account_id=?,
                            category_id=?,project_id=?,note=?,updated_by=?,updated_at=clock_timestamp()
                         WHERE tenant_id=? AND id=? RETURNING
                        """
                                + FIELDS,
                        Entry::row,
                        form.type,
                        form.date,
                        form.amount,
                        form.accountId,
                        form.toAccountId,
                        form.categoryId,
                        form.projectId,
                        form.note,
                        user.id(),
                        tenantId,
                        id);
        DbScope.audit(db, tenantId, user.id(), "ledger.entry.update", id.toString());
        return result;
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(
            @PathVariable UUID tenantId,
            @PathVariable UUID id,
            @AuthenticationPrincipal CurrentUser user,
            @RequestParam(required = false) Instant expectedUpdatedAt) {
        gate.write(tenantId, user);
        locked(tenantId, id, expectedUpdatedAt);
        db.update("DELETE FROM ledger_entry WHERE tenant_id=? AND id=?", tenantId, id);
        DbScope.audit(db, tenantId, user.id(), "ledger.entry.delete", id.toString());
    }

    private Entry locked(UUID tenant, UUID id, Instant expectedUpdatedAt) {
        var entry =
                lookup(tenant, id, true).stream().findFirst().orElseThrow(CatalogStore::missing);
        if (expectedUpdatedAt != null && !expectedUpdatedAt.equals(entry.updatedAt))
            throw CatalogStore.conflict();
        return entry;
    }

    private List<Entry> lookup(UUID tenant, UUID id, boolean lock) {
        return db.query(
                "SELECT "
                        + FIELDS
                        + " FROM ledger_entry WHERE tenant_id=? AND id=?"
                        + (lock ? " FOR UPDATE" : ""),
                Entry::row,
                tenant,
                id);
    }

    private void checkReferences(UUID tenant, Form form, Entry previous) {
        // Shared row locks serialize reference validation with concurrent archiving of these
        // dimensions.
        reference(
                "ledger_account",
                tenant,
                form.accountId,
                previous == null ? null : previous.accountId);
        reference(
                "ledger_account",
                tenant,
                form.toAccountId,
                previous == null ? null : previous.toAccountId);
        reference(
                "ledger_project",
                tenant,
                form.projectId,
                previous == null ? null : previous.projectId);
        if (form.categoryId != null) {
            var category =
                    db
                            .query(
                                    "SELECT type,archived FROM ledger_category WHERE tenant_id=?"
                                        + " AND id=? FOR SHARE",
                                    (rs, n) -> new Category(rs.getString(1), rs.getBoolean(2)),
                                    tenant,
                                    form.categoryId)
                            .stream()
                            .findFirst()
                            .orElseThrow(CatalogStore::missing);
            if (!category.type.equals(form.type)
                    || (category.archived
                            && (previous == null || !form.categoryId.equals(previous.categoryId))))
                throw CatalogStore.invalid();
        }
    }

    private record Category(String type, boolean archived) {}

    private void reference(String table, UUID tenant, UUID id, UUID prior) {
        if (id == null) return;
        boolean archived =
                db
                        .queryForList(
                                "SELECT archived FROM "
                                        + table
                                        + " WHERE tenant_id=? AND id=? FOR SHARE",
                                Boolean.class,
                                tenant,
                                id)
                        .stream()
                        .findFirst()
                        .orElseThrow(CatalogStore::missing);
        if (archived && !id.equals(prior)) throw CatalogStore.invalid();
    }
}
