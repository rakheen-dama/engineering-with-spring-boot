package com.engineeringwithspringboot.showcase.instagram.processing.web;

import com.engineeringwithspringboot.showcase.instagram.processing.support.Refused.Code;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Who may call what. Every request carries {@code X-Caller-Token}, which names one caller at this service ({@code callers.*}
 * in the config), and {@link CallerRules} says which paths that caller may use. Nothing is read from the body before this.
 * {@link PlainPaths} has run by now, so the raw path and the one the dispatcher sees are the same. The actuator has a port
 * of its own and no token.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 5)
class CallerTokens extends OncePerRequestFilter {

    static final String HEADER = "X-Caller-Token";

    /** {@code /api} covers {@code /api} and {@code /api/...}, not {@code /apis}; {@code {postId}} is any one segment. */
    record Rule(Pattern paths, String caller) {

        Rule(String prefix, String caller) {
            this(Pattern.compile(prefix.replaceAll("\\{\\w+}", "[^/]+") + "(/.*)?"), caller);
        }

        boolean covers(String path) {
            return paths.matcher(path).matches();
        }
    }

    private final Map<String, String> tokens;      // caller -> its token

    CallerTokens(Environment environment) {
        this.tokens = Binder.get(environment).bind("callers", Bindable.mapOf(String.class, String.class))
                .orElseThrow(() -> new IllegalStateException("no callers configured"));
        tokens.forEach((caller, token) -> {
            // A variable that isn't set is left in the text as it is, and "${GATEWAY_TO_...}" is long enough.
            if (token == null || token.strip().length() < 16 || token.contains("${")) {
                throw new IllegalStateException("callers." + caller + " needs a token of at least 16 characters; is its variable set?");
            }
        });
        if (Set.copyOf(tokens.values()).size() < tokens.size()) {
            throw new IllegalStateException("two callers have the same token: callers." + String.join(", callers.", tokens.keySet()));
        }
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        var caller = caller(token(request));
        if (caller == null) {
            Problems.write(response, Code.CALLER_UNKNOWN);
        } else if (CallerRules.RULES.stream().noneMatch(r -> r.caller().equals(caller) && r.covers(request.getRequestURI()))) {
            Problems.write(response, Code.CALLER_NOT_ALLOWED);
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
}
