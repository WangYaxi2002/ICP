package io.icp;

import java.time.Instant;
import java.util.*;

/** Durable match state plus membership and presence as seen by this transaction. */
public class GameRound {
    private final List<String> players;
    private final List<String> members;
    private final Map<String, Instant> lastSeen;
    private final Set<String> departed;
    private final Set<String> online;
    private final String host;
    private final String referee;
    private final Map<String, Object> settings;
    private final Map<String, Object> data;
    private final Instant now;
    private String phase;
    private String status;
    private long phaseSeq;
    private Instant deadline;
    final List<Map<String, Object>> reports = new ArrayList<>();

    GameRound(
            List<String> players,
            List<String> members,
            Map<String, Instant> lastSeen,
            Set<String> departed,
            String host,
            String referee,
            Map<String, Object> settings,
            Map<String, Object> data,
            Instant now,
            String phase,
            String status,
            long phaseSeq,
            Instant deadline) {
        this.players = List.copyOf(players);
        this.members = List.copyOf(members);
        this.lastSeen = Map.copyOf(lastSeen);
        this.departed = Set.copyOf(departed);
        this.host = host;
        this.referee = referee;
        this.settings = Map.copyOf(settings);
        this.data = data;
        this.now = now;
        this.phase = phase;
        this.status = status;
        this.phaseSeq = phaseSeq;
        this.deadline = deadline;
        var connected = new LinkedHashSet<String>();
        for (String id : members) {
            Instant seen = lastSeen.get(id);
            if (seen != null && seen.isAfter(now.minusSeconds(30))) connected.add(id);
        }
        online = Collections.unmodifiableSet(connected);
    }

    public List<String> players() {
        return players;
    }

    public List<String> members() {
        return members;
    }

    public Set<String> departed() {
        return departed;
    }

    public Set<String> online() {
        return online;
    }

    public Map<String, Instant> lastSeen() {
        return lastSeen;
    }

    public String host() {
        return host;
    }

    public String referee() {
        return referee;
    }

    public Map<String, Object> settings() {
        return settings;
    }

    public Map<String, Object> data() {
        return data;
    }

    public Instant now() {
        return now;
    }

    public String phase() {
        return phase;
    }

    public String status() {
        return status;
    }

    public long phaseSeq() {
        return phaseSeq;
    }

    public Instant deadline() {
        return deadline;
    }

    public void transition(String name, int seconds) {
        if (seconds < 0 || name == null || name.isBlank())
            throw new IllegalArgumentException("Invalid game phase");
        phase = name;
        status = "RUNNING";
        phaseSeq++;
        deadline = seconds == 0 ? null : now.plusSeconds(seconds);
    }

    public void report(Map<String, Object> publicReport) {
        reports.add(new LinkedHashMap<>(publicReport));
    }

    public void finish() {
        if ("FINISHED".equals(status)) return;
        phase = "FINISHED";
        status = "FINISHED";
        phaseSeq++;
        deadline = null;
        if (data.get("report") instanceof Map<?, ?> entry) {
            var result = new LinkedHashMap<String, Object>();
            entry.forEach((key, value) -> result.put((String) key, value));
            report(result);
        }
    }
}
