package io.icp;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.csrf.*;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;

@Configuration
class AuthSecurity {
    @Bean
    BCryptPasswordEncoder passwords() {
        return new BCryptPasswordEncoder(12);
    }

    @Bean
    HttpSessionCsrfTokenRepository csrfTokens() {
        return new HttpSessionCsrfTokenRepository();
    }

    @Bean
    HttpSessionSecurityContextRepository contexts() {
        return new HttpSessionSecurityContextRepository();
    }

    @Bean
    SecurityFilterChain apiSecurity(
            HttpSecurity http,
            JdbcTemplate db,
            HttpSessionCsrfTokenRepository csrf,
            HttpSessionSecurityContextRepository contexts)
            throws Exception {
        http.csrf(config -> config.csrfTokenRepository(csrf))
                .securityContext(config -> config.securityContextRepository(contexts))
                .requestCache(config -> config.disable())
                .formLogin(config -> config.disable())
                .httpBasic(config -> config.disable())
                .logout(config -> config.disable())
                .authorizeHttpRequests(
                        rules ->
                                rules.requestMatchers(
                                                HttpMethod.GET,
                                                "/api/v1/health",
                                                "/api/v1/auth/csrf",
                                                "/api/v1/invitations/*")
                                        .permitAll()
                                        .requestMatchers(
                                                HttpMethod.POST,
                                                "/api/v1/auth/login",
                                                "/api/v1/auth/register")
                                        .permitAll()
                                        .anyRequest()
                                        .authenticated())
                .exceptionHandling(
                        config ->
                                config.authenticationEntryPoint(
                                                (req, res, e) ->
                                                        reject(res, 401, "UNAUTHENTICATED"))
                                        .accessDeniedHandler(
                                                (req, res, e) ->
                                                        reject(
                                                                res,
                                                                403,
                                                                e instanceof CsrfException
                                                                        ? "CSRF_INVALID"
                                                                        : "FORBIDDEN")))
                .addFilterBefore(new SessionGuard(db), AuthorizationFilter.class);
        return http.build();
    }

    static void reject(HttpServletResponse res, int status, String code) throws IOException {
        res.setStatus(status);
        res.setContentType("application/json");
        res.getWriter().write("{\"code\":\"" + code + "\"}");
    }

    static class SessionGuard extends OncePerRequestFilter {
        final JdbcTemplate db;

        SessionGuard(JdbcTemplate db) {
            this.db = db;
        }

        @Override
        protected void doFilterInternal(
                HttpServletRequest req, HttpServletResponse res, FilterChain chain)
                throws ServletException, IOException {
            var auth = SecurityContextHolder.getContext().getAuthentication();
            if (auth != null && auth.getPrincipal() instanceof CurrentUser user) {
                List<Boolean> state =
                        db.query(
                                """
                                SELECT must_change_password FROM account WHERE id = ? AND enabled AND session_version = ?
                                """,
                                (rs, n) -> rs.getBoolean(1),
                                user.id(),
                                user.sessionVersion());
                if (state.isEmpty()) {
                    SecurityContextHolder.clearContext();
                    var session = req.getSession(false);
                    if (session != null) session.invalidate();
                    reject(res, 401, "SESSION_EXPIRED");
                    return;
                }
                if (state.getFirst()
                        && !List.of(
                                        "/api/v1/auth/me",
                                        "/api/v1/me",
                                        "/api/v1/auth/csrf",
                                        "/api/v1/auth/logout",
                                        "/api/v1/auth/change-password")
                                .contains(req.getServletPath())) {
                    reject(res, 403, "PASSWORD_CHANGE_REQUIRED");
                    return;
                }
            }
            chain.doFilter(req, res);
        }
    }
}
