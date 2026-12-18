package io.icp;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.util.UUID;

@Entity
@Table(name = "account")
class Account {
    @Id UUID id;
    String username;

    @Column(name = "display_name")
    String displayName;

    @Column(name = "password_hash")
    String passwordHash;

    boolean enabled;

    @Column(name = "platform_admin")
    boolean platformAdmin;

    @Column(name = "session_version")
    int sessionVersion;

    @Column(name = "must_change_password")
    boolean mustChangePassword;

    protected Account() {}

    CurrentUser principal(UUID tenant) {
        return new CurrentUser(id, sessionVersion, tenant);
    }
}
