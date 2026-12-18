package io.icp;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.util.*;

@Service
class IdentityService implements ApplicationRunner {
    private final JdbcTemplate db;
    private final AccountRepository accounts;
    private final PasswordEncoder encoder;
    private final InviteService invites;
    private final String bootstrapUsername;
    private final String bootstrapPassword;
    private final String dummyHash;

    IdentityService(
            JdbcTemplate db,
            AccountRepository accounts,
            PasswordEncoder encoder,
            InviteService invites,
            @Value("${icp.admin.username}") String bootstrapUsername,
            @Value("${icp.admin.password}") String bootstrapPassword) {
        this.db = db;
        this.accounts = accounts;
        this.encoder = encoder;
        this.invites = invites;
        this.bootstrapUsername = bootstrapUsername;
        this.bootstrapPassword = bootstrapPassword;
        this.dummyHash = encoder.encode(UUID.randomUUID().toString());
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        if (Boolean.TRUE.equals(
                db.queryForObject(
                        "SELECT EXISTS(SELECT 1 FROM account WHERE platform_admin)",
                        Boolean.class))) return;
        String name = username(bootstrapUsername);
        if (!validPassword(bootstrapPassword, 12))
            throw new IllegalStateException(
                    "Set ICP_ADMIN_PASSWORD to at least 12 characters and at most 72 UTF-8 bytes");
        int inserted =
                db.update(
                        """
                        INSERT INTO account(username,display_name,password_hash,platform_admin) VALUES (?,?,?,true)
                        ON CONFLICT (lower(username)) DO NOTHING
                        """,
                        name,
                        name,
                        encoder.encode(bootstrapPassword));
        if (inserted == 0
                && !Boolean.TRUE.equals(
                        db.queryForObject(
                                "SELECT EXISTS (SELECT 1 FROM account WHERE"
                                        + " lower(username)=lower(?) AND platform_admin)",
                                Boolean.class,
                                name))) {
            throw new IllegalStateException("ICP_ADMIN_USERNAME is already in use");
        }
        if (inserted > 0) DbScope.audit(db, null, null, "platform.admin_bootstrap", name);
    }

    record Membership(
            UUID tenantId,
            String tenantName,
            List<UUID> roleIds,
            List<String> roleNames,
            List<RoleLabel> roles) {}

    record Me(
            UUID id,
            String username,
            String displayName,
            boolean platformAdmin,
            boolean mustChangePassword,
            UUID activeTenantId,
            List<Membership> memberships) {}

    @Transactional(readOnly = true)
    public CurrentUser login(String name, String password) {
        if (name == null
                || name.length() > 64
                || password == null
                || password.getBytes(StandardCharsets.UTF_8).length > 72)
            throw invalidCredentials();
        Account a = accounts.findForLogin(name.strip()).orElse(null);
        boolean match = encoder.matches(password, a == null ? dummyHash : a.passwordHash);
        if (!match || a == null || !a.enabled) throw invalidCredentials();
        return a.principal(null);
    }

    @Transactional
    public CurrentUser register(String name, String displayName, String password, String token) {
        UUID invitationId = invites.lockForRegistration(token);
        var account = createLocalAccount(name, displayName, password, false);
        invites.bindRegistration(invitationId, account.accountId());
        db.queryForObject("SELECT set_config('app.tenant_id','',true)", String.class);
        DbScope.audit(
                db, null, account.accountId(), "account.register", account.accountId().toString());
        return new CurrentUser(account.accountId(), 0, null);
    }

    record CreatedAccount(
            UUID accountId, String username, String displayName, boolean mustChangePassword) {}

    CreatedAccount createLocalAccount(
            String name, String displayName, String password, boolean forcePasswordChange) {
        String normalized = username(name);
        if (!validPassword(password, 10))
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_PASSWORD");
        if (displayName != null && displayName.strip().length() > 100)
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_DISPLAY_NAME");
        String label =
                displayName == null || displayName.isBlank() ? normalized : displayName.strip();
        try {
            UUID id =
                    db.queryForObject(
                            """
                            INSERT INTO account(username,display_name,password_hash,must_change_password)
                            VALUES(?,?,?,?) RETURNING id
                            """,
                            UUID.class,
                            normalized,
                            label,
                            encoder.encode(password),
                            forcePasswordChange);
            return new CreatedAccount(id, normalized, label, forcePasswordChange);
        } catch (DuplicateKeyException duplicate) {
            throw new ApiException(HttpStatus.CONFLICT, "USERNAME_TAKEN");
        }
    }

    @Transactional
    public CurrentUser changePassword(CurrentUser user, String current, String replacement) {
        Account a = accounts.lockById(user.id()).orElseThrow(this::invalidCredentials);
        if (!a.enabled || a.sessionVersion != user.sessionVersion()) throw invalidCredentials();
        if (current == null
                || current.getBytes(StandardCharsets.UTF_8).length > 72
                || !encoder.matches(current, a.passwordHash)) throw invalidCredentials();
        if (!validPassword(replacement, 10) || current.equals(replacement))
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_PASSWORD");
        a.passwordHash = encoder.encode(replacement);
        a.mustChangePassword = false;
        a.sessionVersion++;
        DbScope.audit(db, null, a.id, "account.password_change", a.id.toString());
        return a.principal(user.activeTenantId());
    }

    @Transactional(readOnly = true)
    public CurrentUser select(CurrentUser user, UUID tenant) {
        if (tenant == null) throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_TENANT");
        DbScope.tenant(db, tenant);
        boolean allowed =
                Boolean.TRUE.equals(
                        db.queryForObject(
                                """
                                SELECT EXISTS (SELECT 1 FROM membership m JOIN tenant t ON t.id=m.tenant_id
                                WHERE m.tenant_id=? AND m.account_id=? AND m.enabled AND t.enabled)
                                """,
                                Boolean.class,
                                tenant,
                                user.id()));
        if (!allowed) throw new ApiException(HttpStatus.FORBIDDEN, "TENANT_ACCESS_DENIED");
        return new CurrentUser(user.id(), user.sessionVersion(), tenant);
    }

    @Transactional(readOnly = true)
    public Me me(CurrentUser user) {
        Account account = accounts.findById(user.id()).orElseThrow(this::invalidCredentials);
        DbScope.account(db, user.id());
        record Tenant(UUID id, String name) {}
        List<Tenant> tenants =
                db.query(
                        """
                        SELECT t.id,t.name FROM tenant t JOIN membership m ON m.tenant_id=t.id
                        WHERE m.account_id=? AND m.enabled AND t.enabled ORDER BY t.name,t.id
                        """,
                        (rs, n) -> new Tenant(rs.getObject(1, UUID.class), rs.getString(2)),
                        user.id());
        List<Membership> memberships = new ArrayList<>();
        for (Tenant t : tenants) {
            DbScope.tenant(db, t.id);
            List<RoleLabel> roles =
                    db.query(
                            """
                            SELECT r.id,r.name,r.is_admin FROM member_role mr JOIN tenant_role r ON r.id=mr.role_id AND r.tenant_id=mr.tenant_id
                            WHERE mr.tenant_id=? AND mr.account_id=? ORDER BY r.is_admin DESC,r.name,r.id
                            """,
                            (rs, n) ->
                                    new RoleLabel(
                                            rs.getObject(1, UUID.class),
                                            rs.getString(2),
                                            rs.getBoolean(3)),
                            t.id,
                            user.id());
            memberships.add(
                    new Membership(
                            t.id,
                            t.name,
                            roles.stream().map(RoleLabel::id).toList(),
                            roles.stream().map(RoleLabel::name).toList(),
                            roles));
        }
        UUID active =
                memberships.stream().anyMatch(m -> m.tenantId().equals(user.activeTenantId()))
                        ? user.activeTenantId()
                        : null;
        return new Me(
                account.id,
                account.username,
                account.displayName,
                account.platformAdmin,
                account.mustChangePassword,
                active,
                memberships);
    }

    private static String username(String raw) {
        if (raw == null || !raw.strip().matches("[\\p{L}\\p{N}._@-]{1,64}"))
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_USERNAME");
        return raw.strip();
    }

    static boolean validPassword(String raw, int minimum) {
        return raw != null
                && raw.codePointCount(0, raw.length()) >= minimum
                && raw.getBytes(StandardCharsets.UTF_8).length <= 72;
    }

    private ApiException invalidCredentials() {
        return new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS");
    }
}
