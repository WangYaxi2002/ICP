package io.icp;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.ZoneId;

final class LedgerValues {
    private static final BigDecimal MAX_MONEY = new BigDecimal("999999999999.99");
    private static final ZoneId BOOK_ZONE = ZoneId.of("Asia/Shanghai");

    private LedgerValues() {}

    static String name(String value) {
        if (value == null) throw CatalogStore.invalid();
        String name = value.strip();
        if (name.isBlank()
                || name.codePointCount(0, name.length()) > 100
                || name.codePoints().anyMatch(Character::isISOControl))
            throw CatalogStore.invalid();
        return name;
    }

    static String note(String value) {
        String note = value == null ? "" : value.strip();
        if (note.indexOf(0) >= 0 || note.codePointCount(0, note.length()) > 500)
            throw CatalogStore.invalid();
        return note;
    }

    static BigDecimal money(BigDecimal value) {
        if (value == null
                || value.abs().compareTo(MAX_MONEY) > 0
                || value.stripTrailingZeros().scale() > 2) throw CatalogStore.invalid();
        return value.setScale(2, RoundingMode.UNNECESSARY);
    }

    static LocalDate date(LocalDate value) {
        var date = value == null ? LocalDate.now(BOOK_ZONE) : value;
        if (date.getYear() < 1 || date.getYear() > 9999) throw CatalogStore.invalid();
        return date;
    }
}
