package io.icp;

import java.io.Serializable;
import java.security.Principal;
import java.util.UUID;

public record CurrentUser(UUID id, int sessionVersion, UUID activeTenantId)
        implements Serializable, Principal {
    @Override
    public String getName() {
        return id.toString();
    }
}
