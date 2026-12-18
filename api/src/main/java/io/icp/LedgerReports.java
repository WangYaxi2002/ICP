package io.icp;

import jakarta.servlet.http.HttpServletResponse;

import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/tenants/{tenantId}/ledger")
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
class LedgerReports {
    private final LedgerGate gate;
    private final CatalogStore store;

    LedgerReports(LedgerGate gate, CatalogStore store) {
        this.gate = gate;
        this.store = store;
    }

    private static final String ENTRY_ROWS =
            """
            select e.id,e.type,to_char(e.entry_date,'YYYY-MM-DD') as date,e.amount,e.account_id,
                   e.to_account_id,e.category_id,e.project_id,e.note,e.created_at,e.updated_at,
                   a.name as account_name,d.name as to_account_name,c.name as category_name,p.name as project_name
              from ledger_entry e
              join ledger_account a on (a.tenant_id,a.id)=(e.tenant_id,e.account_id)
              left join ledger_account d on (d.tenant_id,d.id)=(e.tenant_id,e.to_account_id)
              left join ledger_category c on (c.tenant_id,c.id)=(e.tenant_id,e.category_id)
              left join ledger_project p on (p.tenant_id,p.id)=(e.tenant_id,e.project_id)
            """;
    private static final String REGISTER_ORDER =
            " order by e.entry_date desc,e.created_at desc,e.id desc";
    private static final String TOTALS =
            """
            coalesce(sum(e.amount) filter(where e.type='INCOME'),0) as income,
            coalesce(sum(e.amount) filter(where e.type='EXPENSE'),0) as expense
            """;

    record EntryPage(List<Map<String, Object>> items, int page, int pageSize, long total) {}

    @GetMapping("/entries")
    EntryPage entries(
            @PathVariable UUID tenantId,
            @AuthenticationPrincipal CurrentUser user,
            @RequestParam Map<String, String> query) {
        gate.read(tenantId, user);
        var f = LedgerFilters.parse(tenantId, query);
        int page = LedgerFilters.pageNumber(query, "page", 1, Integer.MAX_VALUE);
        int size = LedgerFilters.pageNumber(query, "pageSize", 20, 100);
        long total =
                store.db.queryForObject(
                        "select count(*) from ledger_entry e" + f.where(),
                        Long.class,
                        f.parameters().toArray());
        var args = new ArrayList<>(f.parameters());
        args.add(size);
        args.add((page - 1L) * size);
        var items =
                store.rows(
                        ENTRY_ROWS + f.where() + REGISTER_ORDER + " limit ? offset ?",
                        args.toArray());
        return new EntryPage(items, page, size, total);
    }

    @GetMapping("/stats")
    Map<String, Object> stats(
            @PathVariable UUID tenantId,
            @AuthenticationPrincipal CurrentUser user,
            @RequestParam Map<String, String> query) {
        gate.read(tenantId, user);
        var f = LedgerFilters.parse(tenantId, query);
        var args = f.parameters().toArray();
        String flows = " from ledger_entry e" + f.where() + " and e.type in ('INCOME','EXPENSE') ";
        var stats = new LinkedHashMap<String, Object>();
        var projects = projectRows(tenantId, f);
        var totals = new HashMap<Object, Map<String, Object>>();
        BigDecimal income = BigDecimal.ZERO, expense = BigDecimal.ZERO;
        for (var row :
                store.rows(
                        "select e.project_id," + TOTALS + flows + " group by e.project_id", args)) {
            totals.put(row.get("projectId"), row);
            income = income.add((BigDecimal) row.get("income"));
            expense = expense.add((BigDecimal) row.get("expense"));
        }
        stats.put("income", income);
        stats.put("expense", expense);
        addNet(stats);
        for (var project : projects) {
            var amounts = totals.getOrDefault(project.get("id"), Map.of());
            project.put("income", amounts.getOrDefault("income", BigDecimal.ZERO));
            project.put("expense", amounts.getOrDefault("expense", BigDecimal.ZERO));
            addNet(project);
            var budget = (BigDecimal) project.get("budget");
            var lifetimeExpense = (BigDecimal) project.get("lifetimeExpense");
            project.put("progress", percentage((BigDecimal) project.get("expense"), budget));
            project.put("lifetimeProgress", percentage(lifetimeExpense, budget));
            project.put("overBudget", budget != null && lifetimeExpense.compareTo(budget) > 0);
        }
        stats.put("projects", projects);
        stats.put(
                "categories",
                store.rows(
                        "select c.id,c.name,e.type,"
                                + TOTALS
                                + " from ledger_entry e left join ledger_category c on"
                                + " c.tenant_id=e.tenant_id and c.id=e.category_id"
                                + f.where()
                                + " and e.type in ('INCOME','EXPENSE') group by c.id,c.name,e.type"
                                + " order by e.type,c.name,c.id",
                        args));
        addTrend(stats, f, flows, args);
        stats.put(
                "accounts",
                store.rows(
                        """
                        select id,name,opening_balance,balance,archived from ledger_account_balance
                        where tenant_id=? order by archived,name,id
                        """,
                        tenantId));
        return stats;
    }

    private void addTrend(
            Map<String, Object> stats, LedgerFilters filters, String flows, Object[] args) {
        String month = "to_char(e.entry_date,'YYYY-MM')";
        if (!filters.dailyTrend()) {
            var months =
                    store.rows(
                            "select "
                                    + month
                                    + " as month,"
                                    + TOTALS
                                    + flows
                                    + " group by 1 order by 1",
                            args);
            months.forEach(LedgerReports::addNet);
            stats.put("months", months);
            return;
        }
        // Both grains use the same filtered rows. Months retain their original sparse shape.
        var rows =
                store.rows(
                        "select to_char(e.entry_date,'YYYY-MM-DD') as date,"
                                + month
                                + " as month,"
                                + TOTALS
                                + flows
                                + " group by grouping sets ((e.entry_date),("
                                + month
                                + ")) order by month,date",
                        args);
        var months = new ArrayList<Map<String, Object>>();
        var byDate = new HashMap<String, Map<String, Object>>();
        for (var row : rows) {
            addNet(row);
            if (row.get("date") == null) {
                row.remove("date");
                months.add(row);
            } else {
                row.remove("month");
                byDate.put((String) row.get("date"), row);
            }
        }
        var days = new ArrayList<Map<String, Object>>();
        for (var day = filters.from(); !day.isAfter(filters.to()); day = day.plusDays(1)) {
            String date = day.toString();
            days.add(
                    byDate.computeIfAbsent(
                            date,
                            d ->
                                    Map.of(
                                            "date",
                                            d,
                                            "income",
                                            BigDecimal.ZERO,
                                            "expense",
                                            BigDecimal.ZERO,
                                            "net",
                                            BigDecimal.ZERO)));
        }
        stats.put("months", months);
        stats.put("days", days);
    }

    private List<Map<String, Object>> projectRows(UUID tenant, LedgerFilters f) {
        var rows = new ArrayList<Map<String, Object>>();
        if (!f.ungrouped()) {
            String query =
                    """
                    select p.id,p.name,p.budget,p.archived,coalesce(sum(e.amount),0) as lifetime_expense
                    from ledger_project p left join ledger_entry e
                      on e.tenant_id=p.tenant_id and e.project_id=p.id and e.type='EXPENSE'
                    where p.tenant_id=?
                    """;
            String order = " group by p.id order by p.archived,p.name,p.id";
            if (f.project() == null) rows.addAll(store.rows(query + order, tenant));
            else rows.addAll(store.rows(query + " and p.id=?" + order, tenant, f.project()));
        }
        if (f.project() == null) {
            var ungrouped = new LinkedHashMap<String, Object>();
            ungrouped.put("id", null);
            ungrouped.put("name", null);
            ungrouped.put("budget", null);
            ungrouped.put("archived", false);
            ungrouped.put("lifetimeExpense", null);
            rows.add(ungrouped);
        }
        return rows;
    }

    private static BigDecimal percentage(BigDecimal amount, BigDecimal budget) {
        if (budget == null || budget.signum() == 0) return null;
        return amount.movePointRight(2).divide(budget, 2, RoundingMode.HALF_UP);
    }

    private static void addNet(Map<String, Object> totals) {
        BigDecimal income = (BigDecimal) totals.get("income"),
                expense = (BigDecimal) totals.get("expense");
        totals.put("net", income.subtract(expense));
    }

    @GetMapping("/export.csv")
    void export(
            @PathVariable UUID tenantId,
            @AuthenticationPrincipal CurrentUser user,
            @RequestParam Map<String, String> query,
            HttpServletResponse response)
            throws IOException {
        gate.read(tenantId, user);
        var f = LedgerFilters.parse(tenantId, query);
        boolean english =
                query.getOrDefault("lang", "zh-CN").toLowerCase(Locale.ROOT).startsWith("en");
        response.setContentType("text/csv;charset=UTF-8");
        response.setHeader(
                HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"ledger-entries.csv\"");
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        var out =
                new BufferedWriter(
                        new OutputStreamWriter(response.getOutputStream(), StandardCharsets.UTF_8));
        out.write('\uFEFF');
        out.write(
                english
                        ? "date,type,amount,account,to_account,category,project,note\r\n"
                        : "日期,类型,金额,账户,转入账户,分类,项目,备注\r\n");
        store.db.query(
                con -> {
                    var stmt = con.prepareStatement(ENTRY_ROWS + f.where() + REGISTER_ORDER);
                    stmt.setFetchSize(256);
                    for (int i = 0; i < f.parameters().size(); i++)
                        stmt.setObject(i + 1, f.parameters().get(i));
                    return stmt;
                },
                (RowCallbackHandler) rs -> writeCsvRow(rs, english, out));
        out.flush();
    }

    private static void writeCsvRow(ResultSet rs, boolean english, BufferedWriter out)
            throws SQLException {
        String type = rs.getString("type");
        if (!english)
            type =
                    switch (type) {
                        case "INCOME" -> "收入";
                        case "EXPENSE" -> "支出";
                        case "TRANSFER" -> "内部转账";
                        default -> type;
                    };
        try {
            out.write(rs.getString("date"));
            out.write(',');
            out.write(type);
            out.write(',');
            out.write(rs.getBigDecimal("amount").toPlainString());
            for (String column :
                    List.of(
                            "account_name",
                            "to_account_name",
                            "category_name",
                            "project_name",
                            "note")) {
                out.write(',');
                out.write(csvText(rs.getString(column)));
            }
            out.write("\r\n");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Escape delimiters and neutralize spreadsheet formulas in every user-editable column. */
    static String csvText(String value) {
        if (value == null || value.isEmpty()) return "\"\"";
        String normalized = Normalizer.normalize(value, Normalizer.Form.NFKC);
        int first =
                normalized
                        .codePoints()
                        .dropWhile(
                                cp ->
                                        Character.isWhitespace(cp)
                                                || Character.isSpaceChar(cp)
                                                || Character.getType(cp) == Character.FORMAT)
                        .findFirst()
                        .orElse(-1);
        boolean formula = first >= 0 && "=+-@".indexOf(first) >= 0;
        boolean controlPrefix = "\t\r\n".indexOf(value.charAt(0)) >= 0;
        return "\"" + (formula || controlPrefix ? "'" : "") + value.replace("\"", "\"\"") + "\"";
    }
}
