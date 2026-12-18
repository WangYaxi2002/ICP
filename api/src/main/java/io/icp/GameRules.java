package io.icp;

import java.util.Map;

/** Rules run under the tenant-scoped row lock. Only view() and reports leave the server. */
public interface GameRules {
    String key();

    int minPlayers();

    int maxPlayers();

    void start(GameRound g);

    void act(GameRound g, String actor, String type, Map<String, Object> payload);

    void timeout(GameRound g);

    void leave(GameRound g, String actor);

    Map<String, Object> view(GameRound g, String viewer);

    default void tick(GameRound g) {}
}
