package io.icp;

import static io.icp.RuleValues.*;
import java.time.Instant;
import java.util.*;
import org.springframework.stereotype.Component;

@Component
class GomokuRules implements GameRules {
    private static final int SIZE = 15;
    private static final int[][] DIRECTIONS = {{1,0},{0,1},{1,1},{1,-1}};
    private static final int RECENT_MATCHES = 20;

    public String key() { return "GOMOKU"; }
    public int minPlayers() { return 2; }
    public int maxPlayers() { return 2; }

    public void start(GameRound g) {
        requireMove(g.players().size() == 2);
        g.data().put("history", new ArrayList<>());
        begin(g, g.players().get(0), g.players().get(1));
    }

    private void begin(GameRound g, String black, String white) {
        Map<String,Object> d = g.data();
        d.put("black", black);
        d.put("white", white);
        d.put("turn", black);
        d.put("moves", new ArrayList<>());
        d.put("winningLine", List.of());
        d.put("drawVotes", new ArrayList<>());
        d.put("rematchVotes", new ArrayList<>());
        d.put("reason", null);
        d.put("winner", null);
        d.put("startedAt", g.now().toEpochMilli());
        d.remove("report");
        g.transition("PLAY", 0);
    }

    public void act(GameRound g, String actor, String type, Map<String,Object> payload) {
        requireActor(g.players().contains(actor) && !g.departed().contains(actor));
        if ("rematch".equals(type)) {
            requirePhase("FINISHED".equals(g.phase()) && g.players().stream().noneMatch(g.departed()::contains));
            if (agree(g, "rematchVotes", actor)) begin(g, (String)g.data().get("white"), (String)g.data().get("black"));
            return;
        }
        requirePhase("PLAY".equals(g.phase()));
        switch (type) {
            case "place" -> place(g, actor, payload);
            case "resign" -> end(g, opponent(g, actor), "RESIGNED");
            case "draw" -> {
                if (agree(g, "drawVotes", actor)) end(g, null, "AGREED_DRAW");
            }
            default -> requireMove(false);
        }
    }

    private boolean agree(GameRound g, String field, String actor) {
        List<String> votes = strings(g.data(), field);
        if (!votes.contains(actor)) votes.add(actor);
        return votes.size() == 2;
    }

    private String opponent(GameRound g, String actor) {
        return (String)g.data().get(actor.equals(g.data().get("black")) ? "white" : "black");
    }

    private void place(GameRound g, String actor, Map<String,Object> payload) {
        Map<String,Object> d = g.data();
        requireActor(actor.equals(d.get("turn")));
        int x = integer(payload.get("x"), 0, SIZE-1);
        int y = integer(payload.get("y"), 0, SIZE-1);
        List<Map<String,Object>> moves = rows(d, "moves");
        String[][] board = new String[SIZE][SIZE];
        for (var move : moves) board[number(move,"x")][number(move,"y")] = (String)move.get("player");
        requireMove(board[x][y] == null);
        board[x][y] = actor;
        moves.add(Map.of("x", x, "y", y, "player", actor));
        strings(d,"drawVotes").clear();
        for (int[] direction : DIRECTIONS) {
            int dx = direction[0], dy = direction[1];
            int left = x, top = y;
            while (owned(board, actor, left-dx, top-dy)) {
                left -= dx;
                top -= dy;
            }
            List<Map<String,Integer>> line = new ArrayList<>();
            for (int i=left, j=top; owned(board, actor, i, j); i+=dx, j+=dy)
                line.add(Map.of("x",i,"y",j));
            if (line.size() >= 5) {
                d.put("winningLine", line);
                end(g, actor, "FIVE");
                return;
            }
        }
        if (moves.size() == SIZE*SIZE) end(g, null, "BOARD_FULL");
        else d.put("turn", opponent(g, actor));
    }

    private boolean owned(String[][] board, String actor, int x, int y) {
        return x >= 0 && y >= 0 && x < SIZE && y < SIZE && actor.equals(board[x][y]);
    }

    private void end(GameRound g, String winner, String reason) {
        Map<String,Object> d = g.data();
        d.put("winner", winner);
        d.put("reason", reason);
        d.put("turn", null);
        Map<String,Object> result = new LinkedHashMap<>();
        for (String field : List.of("black","white","moves","winner","reason","winningLine"))
            result.put(field, d.get(field));
        List<Map<String,Object>> history = rows(d,"history");
        history.add(result);
        if (history.size() > RECENT_MATCHES) history.removeFirst();
        d.put("report", result);
        g.finish();
    }

    public void leave(GameRound g, String actor) {
        if ("PLAY".equals(g.phase()) && g.players().contains(actor)) end(g, opponent(g,actor), "LEFT");
    }

    public void tick(GameRound g) {
        if (!"PLAY".equals(g.phase())) return;
        Instant start = Instant.ofEpochMilli(((Number)g.data().get("startedAt")).longValue());
        List<String> absent = g.players().stream().filter(id -> {
            Instant seen = g.lastSeen().getOrDefault(id, start);
            return !seen.isAfter(g.now().minusSeconds(120));
        }).toList();
        if (!absent.isEmpty()) end(g, absent.size() == 2 ? null : opponent(g,absent.getFirst()), "DISCONNECTED");
    }

    public void timeout(GameRound g) { tick(g); }

    public Map<String,Object> view(GameRound g, String viewer) {
        Map<String,Object> result = new LinkedHashMap<>();
        for (String key : List.of("black","white","turn","moves","winner","reason","winningLine","drawVotes","rematchVotes","history"))
            result.put(key, g.data().get(key));
        return result;
    }
}
