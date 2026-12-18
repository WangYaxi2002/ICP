package io.icp;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.*;

@Service
public class InviteService {
    private final JdbcTemplate db;
    private static final SecureRandom RANDOM = new SecureRandom();
    private final CatalogStore catalog;

    public InviteService(JdbcTemplate db, CatalogStore catalog) {
        this.db = db;
        this.catalog = catalog;
    }

    public record Preview(
            String tenantName,
            List<String> roleNames,
            String roleName,
            Instant expiresAt,
            String status,
            boolean registrationAvailable,
            List<RoleLabel> roles) {}

    private record Invite(
            UUID id,
            UUID tenant,
            String tenantName,
            Instant expiresAt,
            String status,
            UUID registeredAccount) {}

    @Transactional
    public String issue(UUID tenantId, UUID actorId, List<UUID> roleIds) {
        DbScope.tenant(db, tenantId);
        DbScope.account(db, actorId);
        if (roleIds == null
                || roleIds.isEmpty()
                || roleIds.size() > 100
                || roleIds.stream().anyMatch(Objects::isNull)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_ROLES");
        }
        Set<UUID> distinctRoles = new LinkedHashSet<>(roleIds);
        for (UUID role : distinctRoles) {
            if (db.queryForList(
                            "SELECT id FROM tenant_role WHERE tenant_id=? AND id=? FOR KEY SHARE",
                            UUID.class,
                            tenantId,
                            role)
                    .isEmpty()) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_ROLES");
            }
        }
        byte[] random = new byte[32];
        RANDOM.nextBytes(random);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(random);
        UUID invitationId =
                db.queryForObject(
                        """
                        INSERT INTO invitation(tenant_id, token_hash, created_by, expires_at)
                        VALUES (?, ?, ?, now() + interval '48 hours') RETURNING id
                        """,
                        UUID.class,
                        tenantId,
                        digest(token),
                        actorId);
        for (UUID role : distinctRoles) {
            db.update(
                    "INSERT INTO invitation_role (tenant_id, invitation_id, role_id) VALUES (?, ?,"
                        + " ?)",
                    tenantId,
                    invitationId,
                    role);
        }
        DbScope.audit(db, tenantId, actorId, "invitation.create", invitationId.toString());
        return token;
    }

    @Transactional(readOnly = true)
    public Preview preview(String token) {
        Invite invite = locate(token, false);
        List<RoleLabel> roles =
                db.query(
                        """
                        SELECT r.id,r.name,r.is_admin FROM invitation_role ir JOIN tenant_role r ON r.id=ir.role_id AND r.tenant_id=ir.tenant_id
                        WHERE ir.tenant_id=? AND ir.invitation_id=? ORDER BY r.name
                        """,
                        (rs, n) ->
                                new RoleLabel(
                                        rs.getObject(1, UUID.class),
                                        rs.getString(2),
                                        rs.getBoolean(3)),
                        invite.tenant,
                        invite.id);
        List<String> names = roles.stream().map(RoleLabel::name).toList();
        return new Preview(
                invite.tenantName,
                names,
                String.join(", ", names),
                invite.expiresAt,
                invite.status,
                invite.registeredAccount == null && "PENDING".equals(invite.status),
                roles);
    }

    @Transactional
    UUID lockForRegistration(String token) {
        Invite invite = locate(token, true);
        usable(invite);
        if (invite.registeredAccount != null)
            throw new ApiException(HttpStatus.CONFLICT, "INVITATION_ALREADY_REGISTERED");
        return invite.id;
    }

    void bindRegistration(UUID invitationId, UUID accountId) {
        int changed =
                db.update(
                        "UPDATE invitation SET registered_account_id=? WHERE id=? AND"
                            + " registered_account_id IS NULL",
                        accountId,
                        invitationId);
        if (changed != 1)
            throw new ApiException(HttpStatus.CONFLICT, "INVITATION_ALREADY_REGISTERED");
    }

    @Transactional
    public UUID accept(String token, UUID actor) {
        catalog.lockAdminChanges();
        if (db.queryForList(
                        "SELECT id FROM account WHERE id=? AND enabled FOR SHARE",
                        UUID.class,
                        actor)
                .isEmpty()) throw new ApiException(HttpStatus.UNAUTHORIZED, "SESSION_EXPIRED");
        DbScope.account(db, actor);
        Invite invitation = locate(token, true);
        usable(invitation);
        if (invitation.registeredAccount != null && !invitation.registeredAccount.equals(actor))
            throw new ApiException(HttpStatus.FORBIDDEN, "INVITATION_ACCOUNT_MISMATCH");
        int added =
                db.update(
                        """
                        INSERT INTO membership(tenant_id,account_id) VALUES (?,?)
                        ON CONFLICT (tenant_id,account_id) DO NOTHING
                        """,
                        invitation.tenant,
                        actor);
        if (added == 0) throw new ApiException(HttpStatus.CONFLICT, "ALREADY_MEMBER");
        int roleCount =
                db.update(
                        """
                        INSERT INTO member_role(tenant_id,account_id,role_id)
                        SELECT tenant_id, ?, role_id FROM invitation_role WHERE invitation_id=? AND tenant_id=?
                        """,
                        actor,
                        invitation.id,
                        invitation.tenant);
        if (roleCount == 0) throw new ApiException(HttpStatus.GONE, "INVITATION_UNAVAILABLE");
        db.update(
                "UPDATE invitation SET used_at=clock_timestamp(), used_by=? WHERE id=? AND"
                    + " tenant_id=?",
                actor,
                invitation.id,
                invitation.tenant);
        DbScope.audit(db, invitation.tenant, actor, "invitation.accept", invitation.id.toString());
        return invitation.tenant;
    }

    private Invite locate(String token, boolean forUpdate) {
        if (token == null || !token.matches("[A-Za-z0-9_-]{43}")) throw missing();
        String hash = digest(token);
        UUID tenant = db.queryForObject("SELECT icp_invite_tenant(?)", UUID.class, hash);
        if (tenant == null) throw missing();
        DbScope.tenant(db, tenant);
        if (forUpdate)
            db.queryForObject("SELECT id FROM tenant WHERE id=? FOR SHARE", UUID.class, tenant);
        return db
                .query(
                        """
                        SELECT i.id, i.tenant_id, t.name, i.expires_at,
                          CASE WHEN i.revoked_at IS NOT NULL THEN 'REVOKED' WHEN i.used_at IS NOT NULL THEN 'USED'
                               WHEN i.expires_at <= clock_timestamp() THEN 'EXPIRED'
                               WHEN NOT t.enabled THEN 'DISABLED' ELSE 'PENDING' END AS status, i.registered_account_id
                        FROM invitation i JOIN tenant t ON t.id=i.tenant_id WHERE i.token_hash=? AND i.tenant_id=?
                        """
                                + (forUpdate ? " FOR UPDATE OF i" : ""),
                        (rs, n) ->
                                new Invite(
                                        rs.getObject(1, UUID.class),
                                        rs.getObject(2, UUID.class),
                                        rs.getString(3),
                                        rs.getTimestamp(4).toInstant(),
                                        rs.getString(5),
                                        rs.getObject(6, UUID.class)),
                        hash,
                        tenant)
                .stream()
                .findFirst()
                .orElseThrow(this::missing);
    }

    private void usable(Invite invite) {
        if (!"PENDING".equals(invite.status))
            throw new ApiException(HttpStatus.GONE, "INVITATION_" + invite.status);
    }

    private ApiException missing() {
        return new ApiException(HttpStatus.NOT_FOUND, "INVITATION_NOT_FOUND");
    }

    private static String digest(String token) {
        try {
            return HexFormat.of()
                    .formatHex(
                            MessageDigest.getInstance("SHA-256")
                                    .digest(token.getBytes(StandardCharsets.US_ASCII)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
