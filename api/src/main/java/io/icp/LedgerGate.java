package io.icp;

import org.springframework.stereotype.Component;

import java.util.UUID;

/**
 * Each ledger controller enters this gate inside the transaction that reads or writes the journal.
 */
@Component
class LedgerGate {
    private final AppCatalog apps;
    private final TenantAccess access;

    LedgerGate(AppCatalog apps, TenantAccess access) {
        this.apps = apps;
        this.access = access;
    }

    void read(UUID tenant, CurrentUser user) {
        require(tenant, user, false);
    }

    void write(UUID tenant, CurrentUser user) {
        require(tenant, user, true);
    }

    private void require(UUID tenant, CurrentUser user, boolean write) {
        apps.requireApp("ledger");
        access.identify(tenant, user);
        var granted = access.permissions(tenant, user.id());
        if (!granted.contains("ledger:book:read")
                || (write && !granted.contains("ledger:book:write"))) {
            throw CatalogStore.denied();
        }
    }
}
