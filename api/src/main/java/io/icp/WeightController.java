package io.icp;

import static io.icp.WeightMetrics.*;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/weight")
@Transactional
class WeightController {
    private static final ZoneId TRACKER_ZONE = ZoneId.of("Asia/Shanghai");
    private static final RowMapper<Entry> ENTRY =
            (rs, n) ->
                    new Entry(
                            rs.getObject("entry_date", LocalDate.class),
                            rs.getBigDecimal("kg"),
                            rs.getString("note"),
                            rs.getTimestamp("created_at").toInstant(),
                            rs.getTimestamp("updated_at").toInstant());
    private final JdbcTemplate db;

    private final AppCatalog catalog;
    private final TenantAccess access;

    WeightController(JdbcTemplate db, AppCatalog catalog, TenantAccess access) {
        this.db = db;
        this.catalog = catalog;
        this.access = access;
    }

    record EntryForm(
            BigDecimal weight,
            String unit,
            String note,
            LocalDate originalDate,
            Instant expectedUpdatedAt,
            Boolean createOnly) {}

    record ProfileForm(BigDecimal heightCm, Goal goal, Profile expectedProfile) {}

    record Confirmation(Boolean confirm) {}

    @GetMapping
    Dashboard dashboard(
            @AuthenticationPrincipal CurrentUser user,
            @RequestParam(defaultValue = "30") String range) {
        scope(user);
        if (!List.of("7", "30", "90", "all").contains(range)) throw invalid("WEIGHT_RANGE");
        var profile =
                db
                        .query(
                                """
                                SELECT height_cm, goal_type, start_kg, target_kg, target_date
                                FROM weight_profile WHERE account_id = ?
                                """,
                                (rs, n) -> {
                                    var type = rs.getString("goal_type");
                                    var goal =
                                            type == null
                                                    ? null
                                                    : new Goal(
                                                            type,
                                                            rs.getBigDecimal("start_kg"),
                                                            rs.getBigDecimal("target_kg"),
                                                            rs.getObject(
                                                                    "target_date",
                                                                    LocalDate.class));
                                    return new Profile(rs.getBigDecimal("height_cm"), goal);
                                },
                                user.id())
                        .stream()
                        .findFirst()
                        .orElse(new Profile(null, null));
        LocalDate today = LocalDate.now(TRACKER_ZONE);
        return summarize(history(user.id(), today, range), profile, today, range);
    }

    private void scope(CurrentUser user) {
        catalog.requireApp("weight");
        access.requireWeight(user);
        DbScope.account(db, user.id());
    }

    private History history(UUID accountId, LocalDate today, String range) {
        if ("all".equals(range)) return History.complete(entries(accountId), today);
        LocalDate since = visibleSince(today, range);
        LocalDate firstWeek = firstWeek(today);
        LocalDate cutoff = since.isBefore(firstWeek) ? since : firstWeek;
        // Count consecutive dates from the latest entry, provided it is today or yesterday.
        // Scanning the account/date key avoids reading historical notes for short-range views.
        return db.query(
                """
                with ranked as (
                    select entry_date, row_number() over days as position,
                           first_value(entry_date) over days as latest
                    from weight_entry where account_id=?
                    window days as (order by entry_date desc)
                ), totals as (
                    select entry_date, position, count(*) over () as total_count,
                           count(*) filter (where latest>=? and latest-entry_date=position-1) over () as streak
                    from ranked
                )
                select e.entry_date,e.kg,e.note,e.created_at,e.updated_at,d.total_count,d.streak
                from totals d join weight_entry e on e.account_id=? and e.entry_date=d.entry_date
                where d.entry_date >= ? or d.position <= 14 order by d.entry_date desc
                """,
                rs -> {
                    if (!rs.next()) return new History(List.of(), 0, 0);
                    int total = rs.getInt("total_count"), streak = rs.getInt("streak");
                    var rows = new ArrayList<Entry>();
                    do {
                        rows.add(ENTRY.mapRow(rs, rows.size()));
                    } while (rs.next());
                    return new History(rows, total, streak);
                },
                accountId,
                today.minusDays(1),
                accountId,
                cutoff);
    }

    private List<Entry> entries(UUID accountId) {
        return db.query(
                """
                SELECT entry_date, kg, note, created_at, updated_at FROM weight_entry
                WHERE account_id = ? ORDER BY entry_date DESC
                """,
                ENTRY,
                accountId);
    }

    @PutMapping("/entries/{date}")
    Entry save(
            @AuthenticationPrincipal CurrentUser user,
            @PathVariable LocalDate date,
            @RequestBody EntryForm form) {
        scope(user);
        if (date.getYear() < 1 || date.isAfter(LocalDate.now(TRACKER_ZONE)))
            throw invalid("WEIGHT_DATE");
        if (form.weight() == null || !precision(form.weight())) throw invalid("WEIGHT_VALUE");
        var kg =
                switch (form.unit() == null ? "" : form.unit()) {
                    case "kg" -> form.weight();
                    case "jin" -> form.weight().multiply(new BigDecimal("0.5"));
                    default -> throw invalid("WEIGHT_UNIT");
                };
        checkKg(kg);
        var note = form.note() == null ? "" : form.note().strip();
        if (note.codePointCount(0, note.length()) > 200) throw invalid("WEIGHT_NOTE");
        boolean createOnly = Boolean.TRUE.equals(form.createOnly());
        if (form.originalDate() != null || form.expectedUpdatedAt() != null) {
            if (createOnly) throw invalid("INVALID_REQUEST");
            LocalDate original = form.originalDate() == null ? date : form.originalDate();
            var updatedAt =
                    form.expectedUpdatedAt() == null
                            ? null
                            : Timestamp.from(form.expectedUpdatedAt());
            try {
                return db
                        .query(
                                """
                                UPDATE weight_entry SET entry_date=?, kg=?, note=?,
                                    updated_at=greatest(clock_timestamp(),updated_at+interval '1 microsecond')
                                WHERE account_id=? AND entry_date=? AND (?::timestamptz IS NULL OR updated_at=?)
                                RETURNING entry_date,kg,note,created_at,updated_at
                                """,
                                ENTRY,
                                date,
                                kg.setScale(2, RoundingMode.HALF_UP),
                                note,
                                user.id(),
                                original,
                                updatedAt,
                                updatedAt)
                        .stream()
                        .findFirst()
                        .orElseThrow(() -> staleOrMissing(user.id(), original));
            } catch (org.springframework.dao.DuplicateKeyException duplicate) {
                throw new ApiException(HttpStatus.CONFLICT, "WEIGHT_DATE_TAKEN");
            }
        }
        return db
                .query(
                        """
                        INSERT INTO weight_entry(account_id,entry_date,kg,note) VALUES(?,?,?,?)
                        ON CONFLICT(account_id, entry_date) DO UPDATE
                           SET kg=excluded.kg, note=excluded.note,
                               updated_at=greatest(clock_timestamp(),weight_entry.updated_at+interval '1 microsecond')
                           WHERE NOT ?
                        RETURNING entry_date,kg,note,created_at,updated_at
                        """,
                        ENTRY,
                        user.id(),
                        date,
                        kg.setScale(2, RoundingMode.HALF_UP),
                        note,
                        createOnly)
                .stream()
                .findFirst()
                .orElseThrow(() -> new ApiException(HttpStatus.CONFLICT, "WEIGHT_DATE_TAKEN"));
    }

    @DeleteMapping("/entries/{date}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(
            @AuthenticationPrincipal CurrentUser user,
            @PathVariable LocalDate date,
            @RequestParam(required = false) Instant expectedUpdatedAt) {
        scope(user);
        var version = expectedUpdatedAt == null ? null : Timestamp.from(expectedUpdatedAt);
        int deleted =
                db.update(
                        """
                        DELETE FROM weight_entry WHERE account_id=? AND entry_date=?
                          AND (?::timestamptz IS NULL OR updated_at=?)
                        """,
                        user.id(),
                        date,
                        version,
                        version);
        if (deleted == 0) throw staleOrMissing(user.id(), date);
    }

    private ApiException staleOrMissing(UUID accountId, LocalDate date) {
        boolean exists =
                Boolean.TRUE.equals(
                        db.queryForObject(
                                "select exists(select 1 from weight_entry where account_id=? and"
                                    + " entry_date=?)",
                                Boolean.class,
                                accountId,
                                date));
        return exists
                ? new ApiException(HttpStatus.CONFLICT, "WEIGHT_STALE_ENTRY")
                : new ApiException(HttpStatus.NOT_FOUND, "NOT_FOUND");
    }

    @DeleteMapping("/entries")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void clear(@AuthenticationPrincipal CurrentUser user, @RequestBody Confirmation confirmation) {
        scope(user);
        if (!Boolean.TRUE.equals(confirmation.confirm())) throw invalid("WEIGHT_CONFIRM");
        db.update("DELETE FROM weight_entry WHERE account_id=?", user.id());
    }

    @PutMapping("/profile")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void profile(@AuthenticationPrincipal CurrentUser user, @RequestBody ProfileForm profile) {
        scope(user);
        BigDecimal height = profile.heightCm();
        if (height != null
                && (height.signum() <= 0
                        || height.compareTo(new BigDecimal("999.99")) > 0
                        || !precision(height))) throw invalid("WEIGHT_HEIGHT");
        Goal goal = profile.goal();
        if (goal != null) {
            if (goal.type() == null
                    || !List.of("lose", "gain", "maintain").contains(goal.type())
                    || goal.targetDate() == null
                    || goal.targetDate().getYear() < 1
                    || goal.targetDate().getYear() > 9999) throw invalid("WEIGHT_GOAL");
            checkKg(goal.startKg());
            checkKg(goal.targetKg());
            int direction = goal.targetKg().compareTo(goal.startKg());
            if (!precision(goal.startKg())
                    || !precision(goal.targetKg())
                    || ("lose".equals(goal.type()) && direction >= 0)
                    || ("gain".equals(goal.type()) && direction <= 0)) throw invalid("WEIGHT_GOAL");
        }
        Profile expected = profile.expectedProfile();
        Goal oldGoal = expected == null ? null : expected.goal();
        // A missing profile reads as all nulls. Recheck the locked row on conflict, including
        // when two devices create their first profile concurrently.
        boolean allowInsert = expected == null || (expected.heightCm() == null && oldGoal == null);
        int changed =
                db.update(
                        """
                        INSERT INTO weight_profile AS p(account_id,height_cm,goal_type,start_kg,target_kg,target_date)
                        SELECT ?,?,?,?,?,? WHERE ? OR EXISTS (SELECT 1 FROM weight_profile WHERE account_id=?)
                        ON CONFLICT(account_id) DO UPDATE SET
                            height_cm=excluded.height_cm, goal_type=excluded.goal_type, start_kg=excluded.start_kg,
                            target_kg=excluded.target_kg, target_date=excluded.target_date
                        WHERE ? OR (p.height_cm,p.goal_type,p.start_kg,p.target_kg,p.target_date)
                                   IS NOT DISTINCT FROM (?,?,?,?,?)
                        """,
                        user.id(),
                        height,
                        goal == null ? null : goal.type(),
                        goal == null ? null : goal.startKg(),
                        goal == null ? null : goal.targetKg(),
                        goal == null ? null : goal.targetDate(),
                        allowInsert,
                        user.id(),
                        expected == null,
                        expected == null ? null : expected.heightCm(),
                        oldGoal == null ? null : oldGoal.type(),
                        oldGoal == null ? null : oldGoal.startKg(),
                        oldGoal == null ? null : oldGoal.targetKg(),
                        oldGoal == null ? null : oldGoal.targetDate());
        if (changed == 0) throw new ApiException(HttpStatus.CONFLICT, "WEIGHT_STALE_PROFILE");
    }

    @GetMapping("/export.csv")
    ResponseEntity<byte[]> export(
            @AuthenticationPrincipal CurrentUser user,
            @RequestParam(defaultValue = "zh-CN") String lang) {
        scope(user);
        var csv =
                new StringBuilder("\uFEFF")
                        .append(
                                lang.startsWith("en")
                                        ? "date,kg,jin,note,updated_at"
                                        : "日期,公斤,斤,备注,更新时间")
                        .append("\r\n");
        for (Entry entry : entries(user.id())) {
            csv.append(entry.date())
                    .append(',')
                    .append(entry.kg().toPlainString())
                    .append(',')
                    .append(entry.kg().multiply(BigDecimal.TWO).toPlainString())
                    .append(',')
                    .append(csvNote(entry.note()))
                    .append(',')
                    .append(entry.updatedAt())
                    .append("\r\n");
        }
        return ResponseEntity.ok()
                .header(
                        HttpHeaders.CONTENT_DISPOSITION,
                        "attachment; filename=\"weight-history.csv\"")
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
                .body(csv.toString().getBytes(StandardCharsets.UTF_8));
    }

    private static String csvNote(String note) {
        var trimmed = note.stripLeading();
        if (!trimmed.isEmpty() && "=+-@".indexOf(trimmed.charAt(0)) >= 0) note = "'" + note;
        return "\"" + note.replace("\"", "\"\"") + "\"";
    }

    private static boolean precision(BigDecimal number) {
        return number.stripTrailingZeros().scale() <= 2;
    }

    private static void checkKg(BigDecimal weight) {
        if (weight == null
                || weight.compareTo(BigDecimal.valueOf(20)) < 0
                || weight.compareTo(BigDecimal.valueOf(400)) > 0) throw invalid("WEIGHT_VALUE");
    }

    private static ApiException invalid(String code) {
        return new ApiException(HttpStatus.BAD_REQUEST, code);
    }
}
