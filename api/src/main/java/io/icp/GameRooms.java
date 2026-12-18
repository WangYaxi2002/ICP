package io.icp;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
@Transactional
class GameRooms {
    static final String PLAY = "games:room:play";
    final JdbcTemplate db;
    private final NamedParameterJdbcTemplate query;
    private final TenantAccess access;
    private final AppCatalog catalog;
    private final ObjectMapper json;
    private final Map<String, GameRules> rules;
    private static final TypeReference<Map<String, Object>> OBJECT = new TypeReference<>() {};
    private static final TypeReference<List<String>> STRINGS = new TypeReference<>() {};

    GameRooms(
            JdbcTemplate db,
            TenantAccess access,
            AppCatalog catalog,
            ObjectMapper json,
            List<GameRules> rules) {
        this.db = db;
        this.query = new NamedParameterJdbcTemplate(db);
        this.access = access;
        this.catalog = catalog;
        this.json = json;
        this.rules =
                rules.stream()
                        .collect(Collectors.toUnmodifiableMap(GameRules::key, Function.identity()));
    }

    record Member(UUID id, String name, String role, Instant lastSeen, boolean present) {}

    record PublicMember(UUID id, String name, String role, boolean online) {}

    record RoomView(
            UUID id,
            String game,
            String name,
            UUID hostId,
            String status,
            String phase,
            long phaseSeq,
            Instant deadlineAt,
            Map<String, Object> settings,
            long version,
            String myRole,
            List<PublicMember> members,
            int minPlayers,
            int maxPlayers,
            Map<String, Object> state) {}

    record Report(
            UUID id,
            UUID roomId,
            String roomName,
            Instant createdAt,
            String game,
            Map<String, Object> data,
            Map<String, Object> names) {}

    record Room(
            UUID id,
            UUID tenant,
            String game,
            String name,
            UUID host,
            String status,
            String phase,
            long phaseSeq,
            Instant deadline,
            Map<String, Object> settings,
            long version,
            Map<String, Object> state,
            List<String> players,
            Set<String> departed,
            boolean closed) {}

    record Create(String game, String name, Map<String, Object> settings) {}

    record Change(String name, Map<String, Object> settings) {}

    record Join(String role) {}

    record Action(String type, Map<String, Object> payload, Long phaseSeq) {}

    private GameRules engine(String key) {
        GameRules engine = key == null ? null : rules.get(key);
        if (engine == null) throw bad("UNKNOWN_GAME");
        return engine;
    }

    private static String name(String raw) {
        if (raw == null
                || raw.isBlank()
                || raw.strip().codePointCount(0, raw.strip().length()) > 80)
            throw bad("INVALID_ROOM_NAME");
        return raw.strip();
    }

    private static Map<String, Object> settings(String game, Map<String, Object> submitted) {
        var value = submitted == null ? Map.<String, Object>of() : submitted;
        if (!"DRAW_GUESS".equals(game)) {
            if (!value.isEmpty()) throw bad("INVALID_GAME_SETTINGS");
            return Map.of();
        }
        if (!Set.of("cycles", "durationSeconds").containsAll(value.keySet()))
            throw bad("INVALID_GAME_SETTINGS");
        Object cycles = value.getOrDefault("cycles", 1);
        Object seconds = value.getOrDefault("durationSeconds", 90);
        if (!(cycles instanceof Integer)
                || !(seconds instanceof Integer)
                || !Set.of(1, 2, 3).contains(cycles)
                || !Set.of(60, 90, 120).contains(seconds)) throw bad("INVALID_GAME_SETTINGS");
        return Map.of("cycles", cycles, "durationSeconds", seconds);
    }

    private static final String PUBLIC_ROOMS =
            """
            SELECT id,tenant_id,game,name,host_id,status,phase,phase_seq,deadline_at,settings,version,
                   '{}'::jsonb AS state,'[]'::jsonb AS players,'[]'::jsonb AS departed,closed
            FROM game_room r WHERE tenant_id=:tenant AND NOT closed
            """;

    @Transactional(readOnly = true)
    public RoomView preview(UUID tenant, UUID id, CurrentUser user) {
        requireAccess(tenant, user);
        Room r =
                query
                        .query(
                                PUBLIC_ROOMS + " AND id=:room",
                                Map.of("tenant", tenant, "room", id),
                                this::readRoom)
                        .stream()
                        .findFirst()
                        .orElseThrow(GameRooms::missing);
        catalog.requireGame(r.game);
        return view(r, members(r), user.id(), false);
    }

    @Transactional(readOnly = true)
    public List<RoomView> list(UUID tenant, CurrentUser user, String game) {
        requireAccess(tenant, user);
        if (game != null) engine(game);
        Set<String> games = catalog.enabledGames();
        if (games.isEmpty() || (game != null && !games.contains(game))) return List.of();
        // Filter before pagination so disabled rooms cannot hide enabled matches.
        var rooms =
                query.query(
                        PUBLIC_ROOMS
                                + """
                                AND game IN (:games)
                                ORDER BY EXISTS(SELECT 1 FROM game_room_member m WHERE m.tenant_id=r.tenant_id AND m.room_id=r.id
                                        AND m.account_id=:actor AND m.left_at IS NULL) DESC,created_at DESC,id LIMIT 100
                                """,
                        Map.of(
                                "tenant",
                                tenant,
                                "games",
                                game == null ? games : Set.of(game),
                                "actor",
                                user.id()),
                        this::readRoom);
        if (rooms.isEmpty()) return List.of();
        var rosters = new HashMap<UUID, List<Member>>();
        query.query(
                MEMBER_SELECT
                        + """
                        WHERE m.tenant_id=:tenant AND m.room_id IN (:rooms) AND m.left_at IS NULL
                        ORDER BY m.joined_at,m.account_id
                        """,
                Map.of("tenant", tenant, "rooms", rooms.stream().map(Room::id).toList()),
                (org.springframework.jdbc.core.RowCallbackHandler)
                        rs ->
                                rosters.computeIfAbsent(
                                                rs.getObject(6, UUID.class),
                                                unused -> new ArrayList<>())
                                        .add(readMember(rs)));
        List<RoomView> result = new ArrayList<>();
        for (Room r : rooms)
            result.add(view(r, rosters.getOrDefault(r.id, List.of()), user.id(), false));
        return result;
    }

    public RoomView create(UUID tenant, CurrentUser user, Create body) {
        requireAccess(tenant, user);
        engine(body.game);
        catalog.requireGame(body.game);
        UUID id =
                db.queryForObject(
                        """
                        INSERT INTO game_room(tenant_id,game,name,host_id,settings) VALUES(?,?,?,?,?::jsonb) RETURNING id
                        """,
                        UUID.class,
                        tenant,
                        body.game,
                        name(body.name),
                        user.id(),
                        json.writeValueAsString(settings(body.game, body.settings)));
        db.update(
                "INSERT INTO game_room_member(tenant_id,room_id,account_id,role)"
                        + " VALUES(?,?,?,'PLAYER')",
                tenant,
                id,
                user.id());
        return result(tenant, id, user.id());
    }

    public RoomView details(UUID tenant, UUID id, CurrentUser user) {
        Room r = authorize(tenant, id, user);
        requireMember(r, user.id());
        r = currentRoom(r);
        touch(r, user.id());
        return view(r, members(r), user.id(), true);
    }

    public RoomView join(UUID tenant, UUID id, CurrentUser user, Join body) {
        Room r = authorize(tenant, id, user);
        r = currentRoom(r);
        String role = body == null || body.role == null ? "PLAYER" : body.role;
        if (!Set.of("PLAYER", "SPECTATOR", "REFEREE").contains(role))
            throw bad("INVALID_ROOM_ROLE");
        var active = members(r).stream().filter(Member::present).toList();
        var existing = active.stream().filter(m -> m.id.equals(user.id())).findFirst().orElse(null);
        if (existing != null && existing.role.equals(role)) {
            touch(r, user.id());
            return result(tenant, id, user.id());
        }
        if (!"WAITING".equals(r.status) && (existing != null || !"SPECTATOR".equals(role)))
            throw conflict("ROOM_IN_PROGRESS");
        if ("REFEREE".equals(role)
                && (!"WORD_CHAIN".equals(r.game)
                        || active.stream().anyMatch(m -> "REFEREE".equals(m.role))))
            throw conflict("REFEREE_UNAVAILABLE");
        if ("PLAYER".equals(role)
                && active.stream().filter(m -> "PLAYER".equals(m.role)).count()
                        >= engine(r.game).maxPlayers()) throw conflict("ROOM_FULL");
        db.update(
                """
                INSERT INTO game_room_member(tenant_id,room_id,account_id,role) VALUES(?,?,?,?)
                ON CONFLICT(tenant_id,room_id,account_id) DO UPDATE SET role=excluded.role,
                    joined_at=CASE WHEN game_room_member.left_at IS NULL THEN game_room_member.joined_at ELSE clock_timestamp() END,
                    left_at=NULL,last_seen_at=clock_timestamp()
                """,
                tenant,
                id,
                user.id(),
                role);
        membershipChanged(r);
        return result(tenant, id, user.id());
    }

    public RoomView edit(UUID tenant, UUID id, CurrentUser user, Change body) {
        Room r = authorize(tenant, id, user);
        requireHost(r, user.id());
        if (!"WAITING".equals(r.status)) throw conflict("ROOM_IN_PROGRESS");
        db.update(
                "UPDATE game_room SET name=?,settings=?::jsonb,version=version+1 WHERE tenant_id=?"
                        + " AND id=?",
                body.name == null ? r.name : name(body.name),
                json.writeValueAsString(
                        body.settings == null ? r.settings : settings(r.game, body.settings)),
                tenant,
                id);
        touch(r, user.id());
        return result(tenant, id, user.id());
    }

    public RoomView start(UUID tenant, UUID id, CurrentUser user) {
        Room r = authorize(tenant, id, user);
        requireHost(r, user.id());
        if (!"WAITING".equals(r.status)) throw conflict("ROOM_IN_PROGRESS");
        touch(r, user.id());
        List<Member> members = members(r);
        List<String> players =
                members.stream()
                        .filter(m -> m.present && "PLAYER".equals(m.role))
                        .map(m -> m.id.toString())
                        .toList();
        GameRules game = engine(r.game);
        if (players.size() < game.minPlayers() || players.size() > game.maxPlayers())
            throw conflict("INVALID_PLAYER_COUNT");
        var g = round(r, members, players, Set.of());
        if (!g.online().containsAll(players)) throw conflict("ROOM_PLAYER_OFFLINE");
        game.start(g);
        if ("WAITING".equals(g.status()))
            throw new IllegalStateException("Game did not choose a starting phase");
        db.update(
                "UPDATE game_room SET players=?::jsonb,departed='[]' WHERE tenant_id=? AND id=?",
                json.writeValueAsString(players),
                tenant,
                id);
        save(r, g);
        return result(tenant, id, user.id());
    }

    public RoomView act(UUID tenant, UUID id, CurrentUser user, Action action) {
        Room r = authorize(tenant, id, user);
        requireMember(r, user.id());
        r = currentRoom(r);
        if ("WAITING".equals(r.status)) throw conflict("GAME_NOT_STARTED");
        if (action.phaseSeq != null && action.phaseSeq != r.phaseSeq) throw conflict("STALE_PHASE");
        if (action.type == null || action.type.isBlank() || action.type.length() > 64)
            throw bad("INVALID_GAME_ACTION");
        Map<String, Object> payload = action.payload == null ? Map.of() : action.payload;
        if (json.writeValueAsBytes(payload).length > 65536) throw bad("INVALID_GAME_ACTION");
        touch(r, user.id());
        var g = round(r, members(r), r.players, r.departed);
        engine(r.game).act(g, user.id().toString(), action.type, payload);
        save(r, g);
        return result(tenant, id, user.id());
    }

    public void leave(UUID tenant, UUID id, CurrentUser user) {
        Room r = authorize(tenant, id, user);
        requireMember(r, user.id());
        r = currentRoom(r);
        db.update(
                "UPDATE game_room_member SET left_at=clock_timestamp() WHERE tenant_id=? AND"
                        + " room_id=? AND account_id=?",
                tenant,
                id,
                user.id());
        List<Member> members = members(r);
        var current = members.stream().filter(Member::present).toList();
        UUID host = r.host;
        if (user.id().equals(host))
            host =
                    current.stream()
                            .min(Comparator.comparingInt(m -> "PLAYER".equals(m.role) ? 0 : 1))
                            .map(Member::id)
                            .orElse(null);
        var departed = new LinkedHashSet<>(r.departed);
        if (!"WAITING".equals(r.status)) departed.add(user.id().toString());
        db.update(
                "UPDATE game_room SET host_id=?,departed=?::jsonb,closed=?,version=version+1 WHERE"
                        + " tenant_id=? AND id=?",
                host,
                json.writeValueAsString(departed),
                current.isEmpty(),
                tenant,
                id);
        if (!"WAITING".equals(r.status)) {
            Room changed = load(tenant, id, false);
            var g = round(changed, members, changed.players, departed);
            engine(r.game).leave(g, user.id().toString());
            if (current.isEmpty() && "RUNNING".equals(g.status())) g.finish();
            save(changed, g);
        }
    }

    @Transactional(readOnly = true)
    public List<Report> reports(UUID tenant, UUID id, CurrentUser user) {
        requireAccess(tenant, user);
        Set<String> games;
        if (id != null) {
            var kind =
                    db
                            .queryForList(
                                    """
                                    SELECT r.game FROM game_room r JOIN game_room_member m ON (r.tenant_id,r.id)=(m.tenant_id,m.room_id)
                                    WHERE r.tenant_id=? AND r.id=? AND m.account_id=?
                                    """,
                                    String.class,
                                    tenant,
                                    id,
                                    user.id())
                            .stream()
                            .findFirst()
                            .orElseThrow(() -> denied("ROOM_MEMBERSHIP_REQUIRED"));
            catalog.requireGame(kind);
            games = Set.of(kind);
        } else {
            games = catalog.enabledGames();
            if (games.isEmpty()) return List.of();
        }
        return query.query(
                """
                SELECT e.id,e.created_at,e.data,r.game,r.id,r.name FROM game_report e
                JOIN game_room r ON (r.tenant_id,r.id)=(e.tenant_id,e.room_id)
                JOIN game_room_member m ON (m.tenant_id,m.room_id)=(r.tenant_id,r.id)
                WHERE e.tenant_id=:tenant AND m.account_id=:actor AND (:room::uuid IS NULL OR r.id=:room)
                      AND r.game IN (:games)
                ORDER BY e.created_at DESC,e.id DESC
                """
                        + (id == null ? " LIMIT 100" : ""),
                new MapSqlParameterSource("tenant", tenant)
                        .addValue("actor", user.id())
                        .addValue("room", id)
                        .addValue("games", games),
                (rs, n) -> {
                    Map<String, Object> envelope = json.readValue(rs.getString(3), OBJECT);
                    return new Report(
                            rs.getObject(1, UUID.class),
                            rs.getObject(5, UUID.class),
                            rs.getString(6),
                            rs.getTimestamp(2).toInstant(),
                            rs.getString(4),
                            json.convertValue(envelope.get("data"), OBJECT),
                            json.convertValue(envelope.get("names"), OBJECT));
                });
    }

    private void requireAccess(UUID tenant, CurrentUser user) {
        access.require(tenant, user, PLAY);
        catalog.requireApp("games");
    }

    private Room authorize(UUID tenant, UUID id, CurrentUser user) {
        requireAccess(tenant, user);
        Room r = load(tenant, id, true);
        catalog.requireGame(r.game);
        if (r.closed) throw missing();
        return r;
    }

    private void requireMember(Room r, UUID actor) {
        if (db.queryForList(
                        "SELECT 1 FROM game_room_member WHERE tenant_id=? AND room_id=? AND"
                                + " account_id=? AND left_at IS NULL",
                        Integer.class,
                        r.tenant,
                        r.id,
                        actor)
                .isEmpty()) throw denied("ROOM_MEMBERSHIP_REQUIRED");
    }

    private void requireHost(Room r, UUID actor) {
        if (!actor.equals(r.host)) throw denied("ROOM_HOST_REQUIRED");
    }

    private void touch(Room r, UUID actor) {
        db.update(
                "UPDATE game_room_member SET last_seen_at=clock_timestamp() WHERE tenant_id=? AND"
                        + " room_id=? AND account_id=? AND left_at IS NULL",
                r.tenant,
                r.id,
                actor);
    }

    private void membershipChanged(Room r) {
        db.update(
                "UPDATE game_room SET version=version+1 WHERE tenant_id=? AND id=?",
                r.tenant,
                r.id);
    }

    private static final String MEMBER_SELECT =
            """
            SELECT m.account_id,a.display_name,m.role,m.last_seen_at,m.left_at IS NULL,m.room_id
            FROM game_room_member m JOIN account a ON a.id=m.account_id
            """;

    private static Member readMember(ResultSet rs) throws SQLException {
        return new Member(
                rs.getObject(1, UUID.class),
                rs.getString(2),
                rs.getString(3),
                rs.getTimestamp(4).toInstant(),
                rs.getBoolean(5));
    }

    private List<Member> members(Room r) {
        return db.query(
                MEMBER_SELECT
                        + " WHERE m.tenant_id=? AND m.room_id=? ORDER BY m.joined_at,m.account_id",
                (rs, n) -> readMember(rs),
                r.tenant,
                r.id);
    }

    private Room load(UUID tenant, UUID id, boolean lock) {
        return db
                .query(
                        "SELECT * FROM game_room WHERE tenant_id=? AND id=?"
                                + (lock ? " FOR UPDATE" : ""),
                        this::readRoom,
                        tenant,
                        id)
                .stream()
                .findFirst()
                .orElseThrow(GameRooms::missing);
    }

    private Room readRoom(ResultSet rs, int index) throws SQLException {
        Timestamp deadline = rs.getTimestamp("deadline_at");
        return new Room(
                rs.getObject("id", UUID.class),
                rs.getObject("tenant_id", UUID.class),
                rs.getString("game"),
                rs.getString("name"),
                rs.getObject("host_id", UUID.class),
                rs.getString("status"),
                rs.getString("phase"),
                rs.getLong("phase_seq"),
                deadline == null ? null : deadline.toInstant(),
                json.readValue(rs.getString("settings"), OBJECT),
                rs.getLong("version"),
                json.readValue(rs.getString("state"), OBJECT),
                json.readValue(rs.getString("players"), STRINGS),
                new LinkedHashSet<>(json.readValue(rs.getString("departed"), STRINGS)),
                rs.getBoolean("closed"));
    }

    private GameRound round(
            Room r, List<Member> members, List<String> players, Set<String> departed) {
        List<String> present = new ArrayList<>();
        Map<String, Instant> seen = new HashMap<>();
        String referee = null;
        for (Member m : members) {
            String id = m.id.toString();
            seen.put(id, m.lastSeen);
            if (m.present) {
                present.add(id);
                if ("REFEREE".equals(m.role)) referee = id;
            }
        }
        return new GameRound(
                players,
                present,
                seen,
                departed,
                r.host == null ? null : r.host.toString(),
                referee,
                r.settings,
                r.state,
                Instant.now(),
                r.phase,
                r.status,
                r.phaseSeq,
                r.deadline);
    }

    private RoomView result(UUID tenant, UUID id, UUID viewer) {
        Room r = load(tenant, id, false);
        return view(r, members(r), viewer, true);
    }

    private RoomView view(Room r, List<Member> members, UUID viewer, boolean details) {
        var g = round(r, members, r.players, r.departed);
        var engine = engine(r.game);
        var current = members.stream().filter(Member::present).toList();
        var people =
                current.stream()
                        .map(
                                m ->
                                        new PublicMember(
                                                m.id,
                                                m.name,
                                                m.role,
                                                g.online().contains(m.id.toString())))
                        .toList();
        String myRole =
                current.stream()
                        .filter(m -> m.id.equals(viewer))
                        .map(Member::role)
                        .findFirst()
                        .orElse(null);
        return new RoomView(
                r.id,
                r.game,
                r.name,
                r.host,
                r.status,
                r.phase,
                r.phaseSeq,
                r.deadline,
                r.settings,
                r.version,
                myRole,
                people,
                engine.minPlayers(),
                engine.maxPlayers(),
                details && !"WAITING".equals(r.status)
                        ? engine.view(g, viewer.toString())
                        : Map.of());
    }

    private void save(Room r, GameRound g) {
        db.update(
                """
                UPDATE game_room SET state=?::jsonb,status=?,phase=?,phase_seq=?,deadline_at=?,version=version+1,
                  next_check_at=clock_timestamp()+interval '3 seconds' WHERE tenant_id=? AND id=?
                """,
                json.writeValueAsString(g.data()),
                g.status(),
                g.phase(),
                g.phaseSeq(),
                g.deadline() == null ? null : Timestamp.from(g.deadline()),
                r.tenant,
                r.id);
        if (!g.reports.isEmpty()) {
            var names = new HashMap<String, String>();
            members(r).forEach(m -> names.put(m.id.toString(), m.name));
            for (var report : g.reports)
                db.update(
                        "INSERT INTO game_report(tenant_id,room_id,data) VALUES(?,?,?::jsonb)",
                        r.tenant,
                        r.id,
                        json.writeValueAsString(Map.of("data", report, "names", names)));
        }
    }

    // The caller holds the room row lock. Reload the snapshot only if advancing the game persisted a change.
    private Room currentRoom(Room locked) {
        return advance(locked) ? load(locked.tenant, locked.id, false) : locked;
    }

    private boolean advance(Room r) {
        if (!"RUNNING".equals(r.status)) return false;
        var g = round(r, members(r), r.players, r.departed);
        String before = json.writeValueAsString(r.state);
        GameRules game = engine(r.game);
        if (g.deadline() != null && !g.deadline().isAfter(g.now())) game.timeout(g);
        if ("RUNNING".equals(g.status())) game.tick(g);
        if (g.phaseSeq() != r.phaseSeq
                || !g.reports.isEmpty()
                || !before.equals(json.writeValueAsString(g.data()))) {
            save(r, g);
            return true;
        }
        return false;
    }

    // The global tenant directory supplies scope only. Every game query still runs under RLS.
    @Transactional(readOnly = true)
    public List<UUID> tenantIds() {
        return db.queryForList("SELECT id FROM tenant WHERE enabled", UUID.class);
    }

    @Transactional(readOnly = true)
    public List<UUID> dueRooms(UUID tenant, Set<String> enabledGames) {
        DbScope.tenant(db, tenant);
        return query.queryForList(
                """
                SELECT id FROM game_room WHERE tenant_id=:tenant AND game IN (:games) AND status='RUNNING' AND NOT closed
                  AND next_check_at<=clock_timestamp() ORDER BY next_check_at,id LIMIT 100
                """,
                Map.of("tenant", tenant, "games", enabledGames),
                UUID.class);
    }

    public void tick(UUID tenant, UUID id) {
        DbScope.tenant(db, tenant);
        var due =
                db.query(
                        """
                        SELECT * FROM game_room WHERE tenant_id=? AND id=? AND status='RUNNING'
                          AND NOT closed AND next_check_at<=clock_timestamp() FOR UPDATE SKIP LOCKED
                        """,
                        this::readRoom,
                        tenant,
                        id);
        if (due.isEmpty() || !catalog.gameEnabled(due.getFirst().game())) return;
        advance(due.getFirst());
        db.update(
                "UPDATE game_room SET next_check_at=clock_timestamp()+interval '3 seconds' WHERE"
                        + " tenant_id=? AND id=?",
                tenant,
                id);
    }

    static ApiException bad(String code) {
        return new ApiException(HttpStatus.BAD_REQUEST, code);
    }

    static ApiException conflict(String code) {
        return new ApiException(HttpStatus.CONFLICT, code);
    }

    static ApiException denied(String code) {
        return new ApiException(HttpStatus.FORBIDDEN, code);
    }

    static ApiException missing() {
        return new ApiException(HttpStatus.NOT_FOUND, "ROOM_NOT_FOUND");
    }
}
