package io.icp;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.csrf.HttpSessionCsrfTokenRepository;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1")
class AuthController {
    private final IdentityService identities;
    private final InviteService invites;
    private final HttpSessionSecurityContextRepository contexts;
    private final HttpSessionCsrfTokenRepository csrf;
    private final JdbcTemplate db;
    private final RedisConnectionFactory redis;

    AuthController(
            IdentityService identities,
            InviteService invites,
            HttpSessionSecurityContextRepository contexts,
            HttpSessionCsrfTokenRepository csrf,
            JdbcTemplate db,
            RedisConnectionFactory redis) {
        this.identities = identities;
        this.invites = invites;
        this.contexts = contexts;
        this.csrf = csrf;
        this.db = db;
        this.redis = redis;
    }

    record Login(String username, String password) {}

    record Registration(String username, String password, String token, String displayName) {}

    record Selection(UUID tenantId) {}

    record Passwords(String currentPassword, String newPassword) {}

    @GetMapping("/health")
    Map<String, String> health() {
        db.queryForObject("SELECT 1", Integer.class);
        try (var connection = redis.getConnection()) {
            if (!"PONG".equals(connection.ping()))
                throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "REDIS_UNAVAILABLE");
        }
        return Map.of("status", "UP");
    }

    @GetMapping("/auth/csrf")
    Map<String, String> csrf(CsrfToken token) {
        return Map.of("headerName", token.getHeaderName(), "token", token.getToken());
    }

    @GetMapping({"/me", "/auth/me"})
    IdentityService.Me me(@AuthenticationPrincipal CurrentUser user) {
        return identities.me(user);
    }

    @PostMapping("/auth/login")
    IdentityService.Me login(
            @RequestBody Login body, HttpServletRequest req, HttpServletResponse res) {
        return establish(identities.login(body.username, body.password), req, res);
    }

    @PostMapping("/auth/register")
    IdentityService.Me register(
            @RequestBody Registration body, HttpServletRequest req, HttpServletResponse res) {
        return establish(
                identities.register(body.username, body.displayName, body.password, body.token),
                req,
                res);
    }

    @PostMapping("/auth/change-password")
    IdentityService.Me change(
            @RequestBody Passwords body,
            @AuthenticationPrincipal CurrentUser user,
            HttpServletRequest req,
            HttpServletResponse res) {
        return establish(
                identities.changePassword(user, body.currentPassword, body.newPassword), req, res);
    }

    @PostMapping("/auth/switch-tenant")
    IdentityService.Me select(
            @RequestBody Selection choice,
            @AuthenticationPrincipal CurrentUser user,
            HttpServletRequest req,
            HttpServletResponse res) {
        return save(identities.select(user, choice.tenantId), req, res);
    }

    @PostMapping("/auth/logout")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void logout(HttpServletRequest req, HttpServletResponse res) {
        var session = req.getSession(false);
        if (session != null) session.invalidate();
        SecurityContextHolder.clearContext();
    }

    @GetMapping("/invitations/{token}")
    InviteService.Preview preview(@PathVariable String token) {
        return invites.preview(token);
    }

    @PostMapping("/invitations/{token}/accept")
    IdentityService.Me accept(
            @PathVariable String token,
            @AuthenticationPrincipal CurrentUser user,
            HttpServletRequest req,
            HttpServletResponse res) {
        UUID tenant = invites.accept(token, user.id());
        return save(new CurrentUser(user.id(), user.sessionVersion(), tenant), req, res);
    }

    private IdentityService.Me establish(
            CurrentUser user, HttpServletRequest req, HttpServletResponse res) {
        if (req.getSession(false) != null) req.changeSessionId();
        csrf.saveToken(null, req, res);
        return save(user, req, res);
    }

    private IdentityService.Me save(
            CurrentUser user, HttpServletRequest req, HttpServletResponse res) {
        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(
                UsernamePasswordAuthenticationToken.authenticated(user, null, List.of()));
        SecurityContextHolder.setContext(context);
        contexts.saveContext(context, req, res);
        return identities.me(user);
    }
}
