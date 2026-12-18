package io.icp;

import org.springframework.stereotype.Component;

@Component
class PlatformGate {
    private final CatalogStore store;

    PlatformGate(CatalogStore store) {
        this.store = store;
    }

    void require(CurrentUser user) {
        if (user == null
                || !store.exists(
                        "select 1 from account where id=? and enabled and platform_admin",
                        user.id())) throw CatalogStore.denied();
        store.context(null, user.id());
    }
}
