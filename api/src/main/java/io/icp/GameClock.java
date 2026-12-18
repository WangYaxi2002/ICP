package io.icp;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

/** Poll due rooms in separate transactions, letting other API replicas skip locked rooms. */
@Configuration
@EnableScheduling
class GameClock {
    private static final Logger LOG = LoggerFactory.getLogger(GameClock.class);
    private final GameRooms rooms;

    private final AppCatalog catalog;

    GameClock(GameRooms rooms, AppCatalog catalog) {
        this.rooms = rooms;
        this.catalog = catalog;
    }

    @Scheduled(fixedDelay = 1500)
    public void advanceRooms() {
        var enabledGames = catalog.enabledGames();
        if (enabledGames.isEmpty()) return;
        for (var tenant : rooms.tenantIds()) {
            for (var id : rooms.dueRooms(tenant, enabledGames)) {
                try {
                    rooms.tick(tenant, id);
                } catch (RuntimeException e) {
                    LOG.error("Could not advance game room {} in tenant {}", id, tenant, e);
                }
            }
        }
    }
}
