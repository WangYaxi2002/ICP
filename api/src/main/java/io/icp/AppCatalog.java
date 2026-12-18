package io.icp;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Global availability is evaluated on each request, separately from account and tenant permissions.
 */
@Service
public class AppCatalog {
    public record Game(String code, String nameZh, String nameEn, boolean enabled, int sortOrder) {}

    public record App(
            String code,
            String nameZh,
            String nameEn,
            boolean enabled,
            int sortOrder,
            List<Game> games) {}

    record Edit(String nameZh, String nameEn, boolean enabled, int sortOrder) {}

    private final JdbcTemplate db;

    AppCatalog(JdbcTemplate db) {
        this.db = db;
    }

    List<App> list(boolean includeDisabled) {
        return db.query(
                """
                SELECT item.code, item.parent_code, item.name_zh, item.name_en, item.enabled, item.sort_order
                  FROM platform_app_catalog item
                  LEFT JOIN platform_app_catalog parent ON parent.code = item.parent_code
                 WHERE ? OR (item.enabled AND (item.parent_code IS NULL OR parent.enabled))
                 ORDER BY (item.parent_code IS NOT NULL), item.sort_order, item.code
                """,
                rs -> {
                    var apps = new LinkedHashMap<String, App>();
                    while (rs.next()) {
                        String code = rs.getString("code");
                        String parent = rs.getString("parent_code");
                        String zh = rs.getString("name_zh");
                        String en = rs.getString("name_en");
                        boolean enabled = rs.getBoolean("enabled");
                        int order = rs.getInt("sort_order");
                        if (parent == null) {
                            apps.put(
                                    code, new App(code, zh, en, enabled, order, new ArrayList<>()));
                        } else {
                            apps.get(parent).games().add(new Game(code, zh, en, enabled, order));
                        }
                    }
                    return List.copyOf(apps.values());
                },
                includeDisabled);
    }

    public void requireApp(String code) {
        var flags =
                db.queryForList(
                        "SELECT enabled FROM platform_app_catalog WHERE code = ? AND parent_code IS"
                            + " NULL",
                        Boolean.class,
                        code);
        if (flags.isEmpty()) throw CatalogStore.missing();
        if (!flags.getFirst()) throw new ApiException(HttpStatus.FORBIDDEN, "APP_DISABLED");
    }

    public void requireGame(String kind) {
        var flags =
                db.query(
                        """
                        SELECT app.enabled, game.enabled
                          FROM platform_app_catalog game
                          JOIN platform_app_catalog app ON app.code = game.parent_code
                         WHERE app.code = 'games' AND game.code = ?
                        """,
                        (rs, n) -> new Availability(rs.getBoolean(1), rs.getBoolean(2)),
                        kind);
        if (flags.isEmpty()) throw new ApiException(HttpStatus.BAD_REQUEST, "UNKNOWN_GAME");
        var availability = flags.getFirst();
        if (!availability.app()) throw new ApiException(HttpStatus.FORBIDDEN, "APP_DISABLED");
        if (!availability.game()) throw new ApiException(HttpStatus.FORBIDDEN, "GAME_DISABLED");
    }

    private record Availability(boolean app, boolean game) {}

    private static final String ENABLED_GAMES =
            """
            SELECT game.code FROM platform_app_catalog game
            JOIN platform_app_catalog app ON app.code = game.parent_code
            WHERE app.code = 'games' AND app.enabled AND game.enabled
            """;

    public Set<String> enabledGames() {
        return new LinkedHashSet<>(
                db.queryForList(
                        ENABLED_GAMES + " ORDER BY game.sort_order, game.code", String.class));
    }

    public boolean gameEnabled(String kind) {
        return Boolean.TRUE.equals(
                db.queryForObject(
                        "SELECT EXISTS (" + ENABLED_GAMES + " AND game.code = ?)",
                        Boolean.class,
                        kind));
    }

    void update(String code, String parent, Edit edit, UUID actor) {
        int changed =
                db.update(
                        """
                        UPDATE platform_app_catalog SET name_zh = ?, name_en = ?, enabled = ?, sort_order = ?
                         WHERE code = ? AND parent_code IS NOT DISTINCT FROM ?::text
                        """,
                        edit.nameZh(),
                        edit.nameEn(),
                        edit.enabled(),
                        edit.sortOrder(),
                        code,
                        parent);
        if (changed != 1) throw CatalogStore.missing();
        DbScope.audit(db, null, actor, parent == null ? "app.update" : "game.update", code);
    }
}
