package com.engineeringwithspringboot.showcase.dashboard.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.UriUtils;

/**
 * The dashboard runs commands on this machine, so a web page elsewhere must not be able to make it do so.
 *
 * <ul>
 *   <li><b>DNS rebinding:</b> every request (UI and API) must name the dashboard itself in {@code Host}:
 *       {@code 127.0.0.1:<port>} or {@code localhost:<port>}. A page on {@code evil.example} that rebinds its name to
 *       127.0.0.1 still sends {@code Host: evil.example}: 421.</li>
 *   <li><b>Cross-site requests:</b> anything but GET/HEAD must carry the dashboard's own {@code Origin} and the header
 *       {@code X-Showcase-Dashboard: 1}: 403 otherwise. A custom header can't be sent cross-origin without a CORS
 *       preflight, and there is no CORS configuration, so the preflight fails. There are no cookies to ride on.</li>
 *   <li><b>Cross-site GETs:</b> a GET changes nothing, but some start a process (the log tail), and any page can make
 *       the browser send one (an EventSource, an image). On {@code /api/} a GET is refused (403) when
 *       {@code Sec-Fetch-Site} says another site sent it ({@code cross-site}, or {@code same-site}: another port on
 *       127.0.0.1 is the same site), or when it carries an {@code Origin} other than the dashboard's. Without either
 *       header (curl, scripts) it passes: only a browser carries another page's intent.</li>
 *   <li><b>Framing and injection:</b> {@code X-Frame-Options: DENY}, a Content-Security-Policy that allows scripts from
 *       the dashboard only,
 *       {@code nosniff}, no referrer.</li>
 * </ul>
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class RequestGuard extends OncePerRequestFilter {

    public static final String HEADER = "X-Showcase-Dashboard";
    // Scripts only from the dashboard itself (no inline script: the theme is set by /theme.js). Styles may be inline:
    // Radix's dialogs inject a <style> element (scroll lock); a style can't run code.
    static final String CSP = "default-src 'self'; script-src 'self'; style-src 'self' 'unsafe-inline'; img-src 'self' data:; "
            + "connect-src 'self'; font-src 'self'; object-src 'none'; base-uri 'none'; form-action 'self'; "
            + "frame-ancestors 'none'";
    private static final Set<String> SAFE = Set.of("GET", "HEAD");

    @Override
    protected boolean shouldNotFilterAsyncDispatch() {
        return false;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        response.setHeader("X-Frame-Options", "DENY");
        response.setHeader("Content-Security-Policy", CSP);
        response.setHeader("X-Content-Type-Options", "nosniff");
        response.setHeader("Referrer-Policy", "no-referrer");
        var api = isApi(request.getRequestURI());
        if (api) {
            response.setHeader("Cache-Control", "no-store");
        }
        var port = request.getLocalPort();
        var host = request.getHeader("Host");
        if (host == null || !Set.of("127.0.0.1:" + port, "localhost:" + port).contains(host.toLowerCase())) {
            refuse(response, 421, "Misdirected Request",
                    "the dashboard answers only to http://127.0.0.1:" + port + " and http://localhost:" + port);
            return;
        }
        var allowed = Set.of("http://127.0.0.1:" + port, "http://localhost:" + port);
        if (api) {
            var site = request.getHeader("Sec-Fetch-Site");
            var origin = request.getHeader("Origin");
            if ("cross-site".equals(site) || "same-site".equals(site)
                    || (origin != null && !allowed.contains(origin.toLowerCase()))) {
                refuse(response, 403, "Forbidden", "the API answers only the dashboard's own page (Origin "
                        + allowed.stream().sorted().toList() + ")");
                return;
            }
        }
        if (!SAFE.contains(request.getMethod())) {
            var origin = request.getHeader("Origin");
            if (origin == null || !allowed.contains(origin.toLowerCase())) {
                refuse(response, 403, "Forbidden", "requests that change something must come from the dashboard's own "
                        + "page (Origin " + allowed.stream().sorted().toList() + ")");
                return;
            }
            if (!"1".equals(request.getHeader(HEADER))) {
                refuse(response, 403, "Forbidden", "requests that change something must carry " + HEADER + ": 1");
                return;
            }
        }
        chain.doFilter(request, response);
    }

    /**
     * Whether the path is the API's, decided as routing decides it: after percent-decoding, so {@code /%61pi/...} is
     * the API too. A path that doesn't decode is treated as the API (the stricter checks apply).
     */
    static boolean isApi(String rawPath) {
        try {
            return UriUtils.decode(rawPath, StandardCharsets.UTF_8).startsWith("/api/");
        } catch (IllegalArgumentException e) {
            return true;
        }
    }

    static void refuse(HttpServletResponse response, int status, String title, String detail) throws IOException {
        response.setStatus(status);
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write("{\"type\":\"about:blank\",\"title\":\"" + title + "\",\"status\":" + status
                + ",\"detail\":\"" + detail.replace("\\", "\\\\").replace("\"", "\\\"") + "\"}");
    }
}
