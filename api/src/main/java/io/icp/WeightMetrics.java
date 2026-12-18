package io.icp;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

final class WeightMetrics {
    private WeightMetrics() {}

    record Entry(
            LocalDate date, BigDecimal kg, String note, Instant createdAt, Instant updatedAt) {}

    record Goal(String type, BigDecimal startKg, BigDecimal targetKg, LocalDate targetDate) {}

    record Profile(BigDecimal heightCm, Goal goal) {}

    record Week(LocalDate startDate, int count, BigDecimal averageKg) {}

    record GoalStats(
            int progressPercent, BigDecimal remainingKg, boolean reached, Long estimatedDays) {}

    record Stats(
            BigDecimal latestKg,
            LocalDate latestDate,
            int count,
            BigDecimal averageKg,
            BigDecimal minKg,
            BigDecimal maxKg,
            BigDecimal changeKg,
            int totalCount,
            int weekCount,
            int streak,
            BigDecimal bmi,
            String bmiCategory) {}

    record Dashboard(
            LocalDate today,
            String range,
            List<Entry> entries,
            Stats stats,
            List<Week> weeks,
            Profile profile,
            GoalStats goalStats) {}

    record History(List<Entry> recent, int totalCount, int streak) {
        static History complete(List<Entry> entries, LocalDate today) {
            int streak = 0;
            if (!entries.isEmpty() && !entries.getFirst().date().isBefore(today.minusDays(1))) {
                LocalDate expected = entries.getFirst().date();
                for (Entry entry : entries) {
                    if (!entry.date().equals(expected)) break;
                    streak++;
                    expected = expected.minusDays(1);
                }
            }
            return new History(entries, entries.size(), streak);
        }
    }

    static LocalDate visibleSince(LocalDate today, String range) {
        return range.equals("all") ? LocalDate.MIN : today.minusDays(Integer.parseInt(range) - 1L);
    }

    static LocalDate firstWeek(LocalDate today) {
        return today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).minusWeeks(7);
    }

    // The database returns the requested range, the eight displayed weeks, and the last
    // 14 observations. The last set can span many months for an infrequent logger.
    static Dashboard summarize(History history, Profile profile, LocalDate today, String range) {
        LocalDate since = visibleSince(today, range);
        LocalDate firstWeek = firstWeek(today);
        var selected = new ArrayList<Entry>();
        BigDecimal sum = BigDecimal.ZERO, minimum = null, maximum = null;
        int[] weekCounts = new int[8];
        BigDecimal[] weekSums = new BigDecimal[8];
        Arrays.fill(weekSums, BigDecimal.ZERO);
        for (Entry entry : history.recent()) {
            if (!entry.date().isBefore(since)) {
                selected.add(entry);
                sum = sum.add(entry.kg());
                minimum = minimum == null ? entry.kg() : minimum.min(entry.kg());
                maximum = maximum == null ? entry.kg() : maximum.max(entry.kg());
            }
            long offset = ChronoUnit.DAYS.between(firstWeek, entry.date());
            if (offset >= 0 && offset < 56) {
                int slot = (int) offset / 7;
                weekCounts[slot]++;
                weekSums[slot] = weekSums[slot].add(entry.kg());
            }
        }
        Entry latest = history.recent().isEmpty() ? null : history.recent().getFirst();
        BigDecimal latestKg = latest == null ? null : latest.kg();
        BigDecimal bmi = null;
        String category = null;
        if (profile.heightCm() != null && latestKg != null) {
            var metres = profile.heightCm().movePointLeft(2);
            var value = latestKg.divide(metres.multiply(metres), 8, RoundingMode.HALF_UP);
            category =
                    value.doubleValue() < 18.5
                            ? "underweight"
                            : value.doubleValue() < 24
                                    ? "normal"
                                    : value.doubleValue() < 28 ? "overweight" : "obese";
            bmi = value.setScale(1, RoundingMode.HALF_UP);
        }
        var stats =
                new Stats(
                        latestKg,
                        latest == null ? null : latest.date(),
                        selected.size(),
                        average(sum, selected.size()),
                        minimum,
                        maximum,
                        selected.isEmpty()
                                ? null
                                : selected.getFirst().kg().subtract(selected.getLast().kg()),
                        history.totalCount(),
                        weekCounts[7],
                        history.streak(),
                        bmi,
                        category);
        var weeks = new ArrayList<Week>(8);
        for (int slot = 0; slot < 8; slot++) {
            weeks.add(
                    new Week(
                            firstWeek.plusWeeks(slot),
                            weekCounts[slot],
                            average(weekSums[slot], weekCounts[slot])));
        }
        return new Dashboard(
                today,
                range,
                selected,
                stats,
                weeks,
                profile,
                progress(profile.goal(), history.recent()));
    }

    private static BigDecimal average(BigDecimal sum, int count) {
        return count == 0 ? null : sum.divide(BigDecimal.valueOf(count), 2, RoundingMode.HALF_UP);
    }

    private static BigDecimal remaining(Goal goal, BigDecimal kg) {
        BigDecimal distance =
                switch (goal.type()) {
                    case "lose" -> kg.subtract(goal.targetKg());
                    case "gain" -> goal.targetKg().subtract(kg);
                    default -> kg.subtract(goal.targetKg()).abs().subtract(BigDecimal.ONE);
                };
        return distance.max(BigDecimal.ZERO);
    }

    private static GoalStats progress(Goal goal, List<Entry> all) {
        if (goal == null || all.isEmpty()) return null;
        var left = remaining(goal, all.getFirst().kg());
        boolean reached = left.signum() == 0;
        var initial = remaining(goal, goal.startKg());
        int percent =
                reached
                        ? 100
                        : initial.signum() == 0
                                ? 0
                                : Math.clamp(
                                        (int)
                                                Math.round(
                                                        100
                                                                * (1
                                                                        - left.doubleValue()
                                                                                / initial
                                                                                        .doubleValue())),
                                        0,
                                        99);
        Long estimate = null;
        if (!reached && !goal.type().equals("maintain")) {
            var recent = all.subList(0, Math.min(all.size(), 14));
            if (recent.size() >= 3
                    && ChronoUnit.DAYS.between(recent.getLast().date(), recent.getFirst().date())
                            >= 7) {
                double slope = dailySlope(recent);
                if (goal.type().equals("lose") ? slope < -1e-10 : slope > 1e-10)
                    estimate = (long) Math.ceil(left.doubleValue() / Math.abs(slope) - 1e-10);
            }
        }
        return new GoalStats(percent, left, reached, estimate);
    }

    // Least-squares slope in kg per calendar day (gaps do not count as new observations).
    private static double dailySlope(List<Entry> records) {
        long origin = records.getLast().date().toEpochDay();
        double xMean =
                records.stream()
                        .mapToLong(e -> e.date().toEpochDay() - origin)
                        .average()
                        .orElseThrow();
        double yMean =
                records.stream().mapToDouble(e -> e.kg().doubleValue()).average().orElseThrow();
        double product = 0, squares = 0;
        for (Entry e : records) {
            double x = (e.date().toEpochDay() - origin) - xMean;
            product += x * (e.kg().doubleValue() - yMean);
            squares += x * x;
        }
        return product / squares;
    }
}
