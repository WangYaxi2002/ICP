package io.icp;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** One parameterized entry predicate shared by the register, every breakdown and CSV. */
record LedgerFilters(
        String where,
        List<Object> parameters,
        UUID project,
        boolean ungrouped,
        LocalDate from,
        LocalDate to) {
    boolean dailyTrend() {
        return from != null && to != null && to.toEpochDay() - from.toEpochDay() < 31;
    }

    static LedgerFilters parse(UUID tenant, Map<String, String> query) {
        var clauses = new ArrayList<String>();
        var args = new ArrayList<Object>();
        clauses.add("e.tenant_id=?");
        args.add(tenant);
        LocalDate from = date(query.get("from")), to = date(query.get("to"));
        if (from != null && to != null && to.isBefore(from)) throw CatalogStore.invalid();
        if (from != null) {
            clauses.add("e.entry_date>=?");
            args.add(from);
        }
        if (to != null) {
            clauses.add("e.entry_date<=?");
            args.add(to);
        }
        String type = query.get("type");
        if (type != null && !type.isBlank()) {
            if (!Set.of("INCOME", "EXPENSE", "TRANSFER").contains(type))
                throw CatalogStore.invalid();
            clauses.add("e.type=?");
            args.add(type);
        }
        UUID account = uuid(query.get("accountId"));
        if (account != null) {
            clauses.add("(e.account_id=? or e.to_account_id=?)");
            args.add(account);
            args.add(account);
        }
        UUID category = uuid(query.get("categoryId"));
        if (category != null) {
            clauses.add("e.category_id=?");
            args.add(category);
        }
        boolean ungrouped = "none".equals(query.get("projectId"));
        UUID project = ungrouped ? null : uuid(query.get("projectId"));
        if (ungrouped) clauses.add("e.project_id is null");
        if (project != null) {
            clauses.add("e.project_id=?");
            args.add(project);
        }
        String note = LedgerValues.note(query.get("q"));
        if (!note.isEmpty()) {
            clauses.add("strpos(lower(e.note),lower(?))>0");
            args.add(note);
        }
        return new LedgerFilters(
                " where " + String.join(" and ", clauses),
                List.copyOf(args),
                project,
                ungrouped,
                from,
                to);
    }

    private static LocalDate date(String value) {
        if (value == null || value.isBlank()) return null;
        if (!value.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}")) throw CatalogStore.invalid();
        try {
            LocalDate date = LocalDate.parse(value);
            if (date.getYear() == 0) throw CatalogStore.invalid();
            return date;
        } catch (DateTimeParseException e) {
            throw CatalogStore.invalid();
        }
    }

    private static UUID uuid(String value) {
        if (value == null || value.isBlank()) return null;
        try {
            UUID id = UUID.fromString(value);
            if (!id.toString().equalsIgnoreCase(value)) throw CatalogStore.invalid();
            return id;
        } catch (IllegalArgumentException e) {
            throw CatalogStore.invalid();
        }
    }

    static int pageNumber(Map<String, String> query, String key, int fallback, int max) {
        var value = query.get(key);
        if (value == null) return fallback;
        try {
            int number = Integer.parseInt(value);
            if (number < 1 || number > max) throw CatalogStore.invalid();
            return number;
        } catch (NumberFormatException e) {
            throw CatalogStore.invalid();
        }
    }
}
