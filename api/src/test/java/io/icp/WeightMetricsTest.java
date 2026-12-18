package io.icp;

import static io.icp.WeightMetrics.*;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.*;

class WeightMetricsTest {
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 12);

    private Entry entry(int daysAgo, int hundredths) {
        return new Entry(
                TODAY.minusDays(daysAgo),
                BigDecimal.valueOf(hundredths, 2),
                "",
                Instant.EPOCH,
                Instant.EPOCH);
    }

    @Test
    void boundedSamplePreservesLifetimeStatisticsAndWeeklyBuckets() {
        var rows = new ArrayList<Entry>();
        for (int day = 0; day < 4000; day++) rows.add(entry(day, 6000 + day));
        var profile =
                new Profile(
                        null,
                        new Goal(
                                "lose",
                                new BigDecimal("70"),
                                new BigDecimal("59"),
                                TODAY.plusMonths(3)));
        var full = History.complete(rows, TODAY);
        var range = summarize(full, profile, TODAY, "7");
        int days = (int) (TODAY.toEpochDay() - firstWeek(TODAY).toEpochDay() + 1);
        var sample = new History(rows.subList(0, days), 4000, 4000);
        assertEquals(range, summarize(sample, profile, TODAY, "7"));
        assertEquals(7, range.entries().size());
        assertEquals(4000, range.stats().streak());
        assertEquals(6, range.stats().weekCount());
        assertEquals(8, range.weeks().size());
        assertEquals(7, range.weeks().getFirst().count());
    }

    @Test
    void yesterdayCanContinueAStreakButAGapStopsIt() {
        assertEquals(
                2,
                History.complete(List.of(entry(1, 6700), entry(2, 6700), entry(4, 6700)), TODAY)
                        .streak());
        assertEquals(0, History.complete(List.of(entry(2, 6700), entry(3, 6700)), TODAY).streak());
    }
}
