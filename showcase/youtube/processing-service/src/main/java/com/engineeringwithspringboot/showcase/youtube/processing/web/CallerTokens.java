package com.engineeringwithspringboot.showcase.youtube.processing.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Who may call what (contracts/README.md, "Caller tokens"). Every request carries {@code X-Caller-Token}, which names
 * one caller at this service ({@code callers.*} in the config), and {@link CallerRules} says which paths that caller
 * may use. No token or an unknown one is 401, a caller on a path that isn't its own 403, and a path without a rule is
 * nobody's. Nothing is read from the request body before this check. The actuator has a port of its own and no token.
 * <p>
 * Headers that say on whose behalf a request is made ({@code X-User-Id}) are believed because the
 * rules let only the gateway onto the paths that read them.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 5)
class CallerTokens extends OncePerRequestFilter {

    static final String HEADER = "X-Caller-Token";

    /** Paths that start with {@code prefix}, and the callers allowed there; no callers: open to everyone. */
    record Rule(String prefix, Set<String> callers) {

        static Rule only(String prefix, String... callers) {
            return new Rule(prefix, Set.of(callers));
        }

        static Rule open(String prefix) {
            return new Rule(prefix, Set.of());
        }

        /** {@code /v1} covers {@code /v1} and {@code /v1/...}, not {@code /v10}; {@code /} covers everything. */
        boolean covers(String path) {
            return prefix.equals("/") || path.equals(prefix) || path.startsWith(prefix + "/");
        }
    }

    private final Map<String, String> tokens;      // caller -> its token
    private final List<Rule> rules = CallerRules.RULES;

    CallerTokens(Environment environment) {
        this.tokens = Binder.get(environment).bind("callers", Bindable.mapOf(String.class, String.class))
                .orElseThrow(() -> new IllegalStateException("no callers configured"));
        tokens.forEach((caller, token) -> {
            if (token == null || token.length() < 16) {
                throw new IllegalStateException("callers." + caller + " needs a token of at least 16 characters");
            }
        });
        if (Set.copyOf(tokens.values()).size() < tokens.size()) {
            throw new IllegalStateException("two callers have the same token, so it can't tell them apart: callers."
                    + String.join(", callers.", tokens.keySet()));
        }
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        var path = request.getRequestURI();
        var rule = rules.stream().filter(r -> r.covers(path)).findFirst();     // the first that covers it decides
        if (rule.isPresent() && rule.get().callers().isEmpty()) {
            chain.doFilter(request, response);
            return;
        }
        var caller = caller(token(request));
        if (caller == null) {
            refuse(response, HttpStatus.UNAUTHORIZED, "caller-unknown", "this service answers known callers only");
        } else if (rule.isEmpty() || !rule.get().callers().contains(caller)) {
            refuse(response, HttpStatus.FORBIDDEN, "caller-not-allowed", "this caller may not use this path");
        } else {
            chain.doFilter(request, response);
        }
    }

    /** Storage can't send a header of ours: it puts its token into {@code Authorization: Bearer}. */
    private static String token(HttpServletRequest request) {
        var authorization = request.getHeader(HttpHeaders.AUTHORIZATION);
        return authorization != null && authorization.startsWith("Bearer ")
                ? authorization.substring("Bearer ".length()) : request.getHeader(HEADER);
    }

    /** Compares with every token, each in constant time: how long it takes says nothing about how close a guess was. */
    private String caller(String given) {
        if (given == null) {
            return null;
        }
        var bytes = given.getBytes(StandardCharsets.UTF_8);
        String found = null;
        for (var entry : tokens.entrySet()) {
            if (MessageDigest.isEqual(entry.getValue().getBytes(StandardCharsets.UTF_8), bytes)) {
                found = entry.getKey();
            }
        }
        return found;
    }

    private static void refuse(HttpServletResponse response, HttpStatus status, String code, String detail)
            throws IOException {
        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write("{\"type\":\"about:blank\",\"title\":\"" + status.getReasonPhrase()
                + "\",\"status\":" + status.value() + ",\"detail\":\"" + detail + "\",\"code\":\"" + code + "\"}");
    }
}
