package io.icp;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/tenants/{tenantId}/ledger")
@Transactional
class LedgerDirectory {
    private final LedgerGate gate;
    private final CatalogStore store;

    LedgerDirectory(LedgerGate gate, CatalogStore store) {
        this.gate = gate;
        this.store = store;
    }

    // Only the editable directory fields take part in conflict detection. A transaction
    // changing a computed balance must not prevent an unrelated account edit.
    record ExpectedItem(
            String name, Boolean archived, BigDecimal openingBalance, String type, BigDecimal budget) {
        void check(Map<String, Object> current) {
            if (!Objects.equals(name, current.get("name"))
                    || !Objects.equals(archived, current.get("archived"))
                    || !Objects.equals(type, current.get("type"))
                    || !sameAmount(openingBalance, (BigDecimal) current.get("openingBalance"))
                    || !sameAmount(budget, (BigDecimal) current.get("budget")))
                throw CatalogStore.conflict();
        }

        private static boolean sameAmount(BigDecimal expected, BigDecimal actual) {
            return expected == null ? actual == null : actual != null && expected.compareTo(actual) == 0;
        }
    }

    record AccountForm(
            String name, BigDecimal openingBalance, Boolean archived, ExpectedItem expectedItem) {}

    record CategoryForm(String name, String type, Boolean archived, ExpectedItem expectedItem) {}

    record ProjectForm(String name, BigDecimal budget, Boolean archived, ExpectedItem expectedItem) {}

    private static final String ACCOUNTS =
            "SELECT id,name,opening_balance,balance,archived,created_at FROM ledger_account_balance"
                + " WHERE tenant_id=?";
    private static final String CATEGORIES = "id,name,type,archived,created_at";
    private static final String PROJECTS = "id,name,budget,archived,created_at";
    private static final String SORT = " ORDER BY archived,lower(name),id";

    @GetMapping("/accounts")
    List<Map<String, Object>> accounts(
            @PathVariable UUID tenantId, @AuthenticationPrincipal CurrentUser user) {
        gate.read(tenantId, user);
        return store.rows(ACCOUNTS + SORT, tenantId);
    }

    @PostMapping("/accounts")
    Map<String, Object> addAccount(
            @PathVariable UUID tenantId,
            @AuthenticationPrincipal CurrentUser user,
            @RequestBody AccountForm form) {
        gate.write(tenantId, user);
        var opening =
                LedgerValues.money(
                        form.openingBalance == null ? BigDecimal.ZERO : form.openingBalance);
        UUID id =
                store.db.queryForObject(
                        """
                        INSERT INTO ledger_account(tenant_id,name,opening_balance,archived) VALUES (?,?,?,?) RETURNING id
                        """,
                        UUID.class,
                        tenantId,
                        LedgerValues.name(form.name),
                        opening,
                        Boolean.TRUE.equals(form.archived));
        store.audit(tenantId, user.id(), "ledger.account.create", id.toString());
        return store.one(ACCOUNTS + " AND id=?", tenantId, id);
    }

    @PutMapping("/accounts/{id}")
    Map<String, Object> editAccount(
            @PathVariable UUID tenantId,
            @PathVariable UUID id,
            @AuthenticationPrincipal CurrentUser user,
            @RequestBody AccountForm form) {
        gate.write(tenantId, user);
        if (form.archived == null) throw CatalogStore.invalid();
        if (form.expectedItem != null)
            form.expectedItem.check(
                    store.one(
                            "SELECT name,opening_balance,archived FROM ledger_account"
                                    + " WHERE tenant_id=? AND id=? FOR UPDATE",
                            tenantId,
                            id));
        int changed =
                store.db.update(
                        """
                        UPDATE ledger_account SET name=?,opening_balance=?,archived=? WHERE tenant_id=? AND id=?
                        """,
                        LedgerValues.name(form.name),
                        LedgerValues.money(form.openingBalance),
                        form.archived,
                        tenantId,
                        id);
        if (changed == 0) throw CatalogStore.missing();
        store.audit(tenantId, user.id(), "ledger.account.update", id.toString());
        return store.one(ACCOUNTS + " AND id=?", tenantId, id);
    }

    @GetMapping("/categories")
    List<Map<String, Object>> categories(
            @PathVariable UUID tenantId, @AuthenticationPrincipal CurrentUser user) {
        gate.read(tenantId, user);
        return store.rows(
                "SELECT " + CATEGORIES + " FROM ledger_category WHERE tenant_id=?" + SORT,
                tenantId);
    }

    @PostMapping("/categories")
    Map<String, Object> addCategory(
            @PathVariable UUID tenantId,
            @AuthenticationPrincipal CurrentUser user,
            @RequestBody CategoryForm form) {
        gate.write(tenantId, user);
        categoryType(form.type);
        var result =
                store.one(
                        "INSERT INTO ledger_category(tenant_id,name,type,archived) VALUES (?,?,?,?)"
                            + " RETURNING "
                                + CATEGORIES,
                        tenantId,
                        LedgerValues.name(form.name),
                        form.type,
                        Boolean.TRUE.equals(form.archived));
        store.audit(tenantId, user.id(), "ledger.category.create", result.get("id").toString());
        return result;
    }

    @PutMapping("/categories/{id}")
    Map<String, Object> editCategory(
            @PathVariable UUID tenantId,
            @PathVariable UUID id,
            @AuthenticationPrincipal CurrentUser user,
            @RequestBody CategoryForm form) {
        gate.write(tenantId, user);
        categoryType(form.type);
        if (form.archived == null) throw CatalogStore.invalid();
        var current =
                store.one(
                        "SELECT name,type,archived FROM ledger_category"
                                + " WHERE tenant_id=? AND id=? FOR UPDATE",
                        tenantId,
                        id);
        if (form.expectedItem != null) form.expectedItem.check(current);
        if (!form.type.equals(current.get("type"))) throw CatalogStore.conflict();
        var result =
                store.one(
                        "UPDATE ledger_category SET name=?,archived=? WHERE tenant_id=? AND id=?"
                            + " RETURNING "
                                + CATEGORIES,
                        LedgerValues.name(form.name),
                        form.archived,
                        tenantId,
                        id);
        store.audit(tenantId, user.id(), "ledger.category.update", id.toString());
        return result;
    }

    static void categoryType(String type) {
        if (!"INCOME".equals(type) && !"EXPENSE".equals(type)) throw CatalogStore.invalid();
    }

    @GetMapping("/projects")
    List<Map<String, Object>> projects(
            @PathVariable UUID tenantId, @AuthenticationPrincipal CurrentUser user) {
        gate.read(tenantId, user);
        return store.rows(
                "SELECT " + PROJECTS + " FROM ledger_project WHERE tenant_id=?" + SORT, tenantId);
    }

    @PostMapping("/projects")
    Map<String, Object> addProject(
            @PathVariable UUID tenantId,
            @AuthenticationPrincipal CurrentUser user,
            @RequestBody ProjectForm form) {
        gate.write(tenantId, user);
        var result =
                store.one(
                        "INSERT INTO ledger_project(tenant_id,name,budget,archived) VALUES"
                            + " (?,?,?,?) RETURNING "
                                + PROJECTS,
                        tenantId,
                        LedgerValues.name(form.name),
                        budget(form.budget),
                        Boolean.TRUE.equals(form.archived));
        store.audit(tenantId, user.id(), "ledger.project.create", result.get("id").toString());
        return result;
    }

    @PutMapping("/projects/{id}")
    Map<String, Object> editProject(
            @PathVariable UUID tenantId,
            @PathVariable UUID id,
            @AuthenticationPrincipal CurrentUser user,
            @RequestBody ProjectForm form) {
        gate.write(tenantId, user);
        if (form.archived == null) throw CatalogStore.invalid();
        if (form.expectedItem != null)
            form.expectedItem.check(
                    store.one(
                            "SELECT name,budget,archived FROM ledger_project"
                                    + " WHERE tenant_id=? AND id=? FOR UPDATE",
                            tenantId,
                            id));
        var result =
                store.one(
                        "UPDATE ledger_project SET name=?,budget=?,archived=? WHERE tenant_id=? AND"
                            + " id=? RETURNING "
                                + PROJECTS,
                        LedgerValues.name(form.name),
                        budget(form.budget),
                        form.archived,
                        tenantId,
                        id);
        store.audit(tenantId, user.id(), "ledger.project.update", id.toString());
        return result;
    }

    private static BigDecimal budget(BigDecimal value) {
        if (value == null) return null;
        if (value.signum() < 0) throw CatalogStore.invalid();
        return LedgerValues.money(value);
    }
}
