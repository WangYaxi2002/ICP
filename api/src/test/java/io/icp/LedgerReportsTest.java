package io.icp;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

class LedgerReportsTest {
    @Test
    void dailyTrendRequiresBothBoundsAndAtMost31InclusiveDates() {
        var tenant = UUID.randomUUID();
        assertTrue(
                LedgerFilters.parse(tenant, Map.of("from", "2024-02-15", "to", "2024-03-16"))
                        .dailyTrend());
        assertTrue(
                LedgerFilters.parse(tenant, Map.of("from", "2024-02-29", "to", "2024-02-29"))
                        .dailyTrend());
        assertFalse(
                LedgerFilters.parse(tenant, Map.of("from", "2024-02-15", "to", "2024-03-17"))
                        .dailyTrend());
        assertFalse(LedgerFilters.parse(tenant, Map.of("from", "2024-02-15")).dailyTrend());
        assertFalse(LedgerFilters.parse(tenant, Map.of("to", "2024-03-16")).dailyTrend());
    }

    @Test
    void commonFiltersKeepValuesBoundAndMatchBothSidesOfTransfers() {
        UUID tenant = UUID.randomUUID(), account = UUID.randomUUID(), category = UUID.randomUUID();
        var filters =
                LedgerFilters.parse(
                        tenant,
                        Map.of(
                                "from",
                                "2026-01-01",
                                "to",
                                "2026-01-31",
                                "accountId",
                                account.toString(),
                                "categoryId",
                                category.toString(),
                                "projectId",
                                "none",
                                "type",
                                "EXPENSE",
                                "q",
                                "  A_20%  "));
        assertEquals(
                List.of(
                        tenant,
                        LocalDate.of(2026, 1, 1),
                        LocalDate.of(2026, 1, 31),
                        "EXPENSE",
                        account,
                        account,
                        category,
                        "A_20%"),
                filters.parameters());
        assertTrue(filters.where().contains("(e.account_id=? or e.to_account_id=?)"));
        assertTrue(filters.where().contains("e.project_id is null"));
        assertTrue(filters.where().contains("strpos(lower(e.note),lower(?))"));
        assertFalse(filters.where().contains("A_20%"));
        assertTrue(filters.ungrouped());
    }

    @Test
    void validatesInputsBeforeExportOrAggregation() {
        UUID tenant = UUID.randomUUID();
        assertThrows(
                ApiException.class,
                () -> LedgerFilters.parse(tenant, Map.of("from", "2025-02-29")));
        assertThrows(
                ApiException.class,
                () ->
                        LedgerFilters.parse(
                                tenant, Map.of("from", "2026-01-02", "to", "2026-01-01")));
        assertThrows(
                ApiException.class, () -> LedgerFilters.parse(tenant, Map.of("type", "unknown")));
        assertThrows(
                ApiException.class,
                () -> LedgerFilters.parse(tenant, Map.of("accountId", "0-0-0-0-1")));
        assertThrows(
                ApiException.class,
                () -> LedgerFilters.parse(tenant, Map.of("projectId", "invalid")));
        assertThrows(
                ApiException.class,
                () -> LedgerFilters.pageNumber(Map.of("pageSize", "101"), "pageSize", 20, 100));
    }

    @Test
    void csvPreservesOrdinaryTextAndNeutralizesFormulaPrefixes() {
        assertEquals("\"\"", LedgerReports.csvText(null));
        assertEquals("\"采购,含\"\"税\"\"\n备注\"", LedgerReports.csvText("采购,含\"税\"\n备注"));
        assertEquals("\"'=1+2\"", LedgerReports.csvText("=1+2"));
        assertEquals("\"'\u200b @SUM(1)\"", LedgerReports.csvText("\u200b @SUM(1)"));
        assertEquals("\"'\ttext\"", LedgerReports.csvText("\ttext"));
        assertEquals("\"'\u3000＝1+2\"", LedgerReports.csvText("\u3000＝1+2"));
        assertEquals("\"Safe - detail\"", LedgerReports.csvText("Safe - detail"));
    }
}
