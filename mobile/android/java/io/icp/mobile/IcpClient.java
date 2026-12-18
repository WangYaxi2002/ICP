package io.icp.mobile;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpCookie;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** The only network client used by the APK. No browser cookies or automatic redirects. */
public final class IcpClient {
    interface SessionStore {
        String read(String origin);

        void write(String origin, String cookie);
    }

    static final class Failure extends IOException {
        final String code;

        Failure(String code) {
            super(code);
            this.code = code;
        }
    }

    static final class Response {
        final int status;
        final String text;

        Response(int status, String text) {
            this.status = status;
            this.text = text;
        }
    }

    final String origin;
    private final SessionStore sessions;

    IcpClient(String address, SessionStore sessions) throws Failure {
        origin = normalize(address);
        this.sessions = sessions;
    }

    static String normalize(String address) throws Failure {
        try {
            URI uri = URI.create(address.trim());
            String scheme = uri.getScheme();
            String host = uri.getHost();
            int port = uri.getPort();
            String path = uri.getRawPath();
            // Use only the protocol the user entered. Never retry a failed HTTPS request over HTTP.
            if (!("https".equalsIgnoreCase(scheme) || "http".equalsIgnoreCase(scheme))
                    || host == null
                    || uri.getRawAuthority().endsWith(":")
                    || uri.getUserInfo() != null
                    || uri.getRawQuery() != null
                    || uri.getRawFragment() != null
                    || port == 0
                    || port > 65535
                    || !(path.isEmpty() || path.equals("/") || path.matches("/api/v1/?"))) {
                throw new Failure("BAD_ADDRESS");
            }
            return scheme.toLowerCase(Locale.ROOT)
                    + "://" + host.toLowerCase(Locale.ROOT) + (port < 0 ? "" : ":" + port);
        } catch (IllegalArgumentException | NullPointerException e) {
            throw new Failure("BAD_ADDRESS");
        }
    }

    Response get(String path) throws IOException {
        return call("GET", path, "", Collections.emptyMap(), null);
    }

    Response call(
            String method, String path, String body, Map<String, String> headers, OutputStream csv)
            throws IOException {
        if (!method.matches("GET|POST|PUT|DELETE")
                || !path.startsWith("/")
                || path.startsWith("//")
                || path.indexOf('#') >= 0
                || path.indexOf('\\') >= 0
                || path.contains("\n")
                || path.contains("\r")) throw new Failure("BAD_ADDRESS");
        String resource = path.split("\\?", 2)[0];
        if (!resource.matches(
                        "/(health|me|apps/catalog|auth/(csrf|login|logout|switch-tenant|change-password)|weight(/[a-zA-Z0-9.-]+)*|tenants/[0-9a-fA-F-]+/(access|ledger(/[a-zA-Z0-9.-]+)*))")
                || resource.contains("..")) throw new Failure("BAD_ADDRESS");
        if (csv != null && (!"GET".equals(method) || !resource.endsWith("/export.csv"))) {
            throw new Failure("BAD_ADDRESS");
        }
        HttpURLConnection conn =
                (HttpURLConnection) new URL(origin + "/api/v1" + path).openConnection();
        try {
            conn.setRequestMethod(method);
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(25000);
            conn.setInstanceFollowRedirects(false);
            conn.setUseCaches(false);
            conn.setRequestProperty(
                    "Accept", csv == null ? "application/json" : "text/csv,application/json");
            if (sessions != null) {
                String cookie = sessions.read(origin);
                if (!cookie.isEmpty()) conn.setRequestProperty("Cookie", cookie);
            }
            for (Map.Entry<String, String> h : headers.entrySet()) {
                String key = h.getKey();
                if (key.equalsIgnoreCase("X-CSRF-TOKEN")
                        || key.equalsIgnoreCase("Idempotency-Key")) {
                    conn.setRequestProperty(key, h.getValue());
                }
            }
            if (!body.isEmpty() && !method.equals("GET")) {
                byte[] payload = body.getBytes(StandardCharsets.UTF_8);
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type", "application/json;charset=UTF-8");
                conn.setFixedLengthStreamingMode(payload.length);
                try (OutputStream out = conn.getOutputStream()) {
                    out.write(payload);
                }
            }
            int status = conn.getResponseCode();
            if (status >= 300 && status < 400) throw new Failure("BAD_SERVER");
            if (sessions != null) storeCookies(conn);
            if (status == 204) return new Response(status, "");
            boolean ok = status >= 200 && status < 300;
            String type = conn.getContentType();
            if (ok
                    && (type == null
                            || !type.toLowerCase(Locale.ROOT)
                                    .contains(csv == null ? "json" : "csv"))) {
                throw new Failure("BAD_SERVER");
            }
            try (InputStream input = ok ? conn.getInputStream() : conn.getErrorStream()) {
                if (input == null) return new Response(status, "");
                ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                OutputStream dest = ok && csv != null ? csv : bytes;
                byte[] chunk = new byte[16384];
                int n;
                while ((n = input.read(chunk)) != -1) {
                    dest.write(chunk, 0, n);
                    if (bytes.size() > 16 * 1024 * 1024) throw new Failure("BAD_SERVER");
                }
                return new Response(status, bytes.toString("UTF-8"));
            }
        } finally {
            conn.disconnect();
        }
    }

    private void storeCookies(HttpURLConnection conn) throws IOException {
        for (Map.Entry<String, List<String>> header : conn.getHeaderFields().entrySet()) {
            if (!"Set-Cookie".equalsIgnoreCase(header.getKey())) continue;
            for (String value : header.getValue()) {
                for (HttpCookie cookie : HttpCookie.parse(value)) {
                    String name = cookie.getName();
                    if (!"ICPSESSION".equals(name) && !"ICPLOCALSESSION".equals(name)) continue;
                    if (cookie.getSecure() && !origin.startsWith("https://"))
                        throw new Failure("INSECURE_COOKIE");
                    sessions.write(
                            origin,
                            cookie.hasExpired() || cookie.getValue().isEmpty()
                                    ? ""
                                    : name + "=" + cookie.getValue());
                }
            }
        }
    }
}
