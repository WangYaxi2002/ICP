package io.icp;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.UUID;

class LedgerEntriesTest {
    private final UUID source = UUID.randomUUID();
    private final UUID target = UUID.randomUUID();
    private final UUID category = UUID.randomUUID();
    private final UUID group = UUID.randomUUID();
    private final LocalDate day = LocalDate.of(2026, 1, 31);

    private LedgerEntries.Form form(String type, String amount, UUID destination, UUID label) {
        return new LedgerEntries.Form(
                type,
                day,
                new BigDecimal(amount),
                source,
                destination,
                label,
                group,
                "  合同结算  ",
                null);
    }

    @Test
    void yuanIsExactAndMayOnlyUseFullCents() {
        assertEquals(new BigDecimal("0.10"), LedgerValues.money(new BigDecimal("0.10000")));
        assertEquals(
                new BigDecimal("-999999999999.99"),
                LedgerValues.money(new BigDecimal("-999999999999.99")));
        assertThrows(ApiException.class, () -> LedgerValues.money(new BigDecimal("0.001")));
        assertThrows(ApiException.class, () -> LedgerValues.money(new BigDecimal("1E+99")));
        assertThrows(ApiException.class, () -> form("INCOME", "0", null, null).validated());
        assertThrows(
                ApiException.class, () -> form("EXPENSE", "-0.01", null, category).validated());
    }

    @Test
    void transferAndTaggedIncomeHaveSeparateShapes() {
        var transfer = form("TRANSFER", "10.2", target, null).validated();
        assertEquals(new BigDecimal("10.20"), transfer.amount());
        assertEquals("合同结算", transfer.note());
        assertEquals(group, transfer.projectId());
        assertThrows(ApiException.class, () -> form("TRANSFER", "15", source, null).validated());
        assertThrows(ApiException.class, () -> form("TRANSFER", "15", null, null).validated());
        assertThrows(
                ApiException.class, () -> form("TRANSFER", "15", target, category).validated());
        assertThrows(ApiException.class, () -> form("INCOME", "15", target, null).validated());
        assertThrows(ApiException.class, () -> form("BAD", "15", null, null).validated());
        var income = form("INCOME", "15", null, category).validated();
        assertEquals(category, income.categoryId());
        assertNull(form("EXPENSE", "15", null, null).validated().categoryId());
    }

    @Test
    void formsHonorUnicodeLimitsAndShanghaiDate() {
        var clockZone = ZoneId.of("Asia/Shanghai");
        var before = LocalDate.now(clockZone);
        var chosen = LedgerValues.date(null);
        assertTrue(chosen.equals(before) || chosen.equals(LocalDate.now(clockZone)));
        assertEquals(day, LedgerValues.date(day));
        assertThrows(ApiException.class, () -> LedgerValues.date(LocalDate.of(10000, 1, 1)));
        assertEquals("账户", LedgerValues.name(" 账户 "));
        assertEquals("🌼".repeat(100), LedgerValues.name("🌼".repeat(100)));
        assertThrows(ApiException.class, () -> LedgerValues.name("🌼".repeat(101)));
        assertThrows(ApiException.class, () -> LedgerValues.name("两\n行"));
        assertThrows(ApiException.class, () -> LedgerValues.note("记".repeat(501)));
        assertThrows(ApiException.class, () -> LedgerValues.note("含\u0000零"));
    }

    @Test
    void idempotencyMatchIncludesActorAndEveryFinancialField() {
        var input = form("EXPENSE", "15.0", null, category).validated();
        var actor = UUID.randomUUID();
        var record =
                new LedgerEntries.Entry(
                        UUID.randomUUID(),
                        "EXPENSE",
                        day,
                        new BigDecimal("15.00"),
                        source,
                        null,
                        category,
                        group,
                        input.note(),
                        actor,
                        actor,
                        Instant.EPOCH,
                        Instant.EPOCH);
        assertTrue(record.matches(input, actor));
        assertFalse(record.matches(input, UUID.randomUUID()));
        assertFalse(record.matches(form("EXPENSE", "16", null, category).validated(), actor));
        assertFalse(record.matches(form("INCOME", "15", null, category).validated(), actor));
        assertFalse(record.matches(form("EXPENSE", "15", null, null).validated(), actor));
    }
}
