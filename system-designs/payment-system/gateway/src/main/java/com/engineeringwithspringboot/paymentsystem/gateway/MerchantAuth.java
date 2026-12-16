package com.engineeringwithspringboot.paymentsystem.gateway;

import com.engineeringwithspringboot.paymentsystem.gateway.Credentials.Credential;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.InstantSource;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Who is calling, before any route runs. Episode 2's {@code gateway.auth}:
 * <ul>
 *   <li>{@code api-key} ❌: {@code Authorization: Bearer sk_...}, Stripe's scheme. The secret travels with every
 *       request, so anyone who sees one request (a proxy log, a leaked trace) can send any request, again and again,
 *       with any body.</li>
 *   <li>{@code signed}: AWS-style request signing. The merchant sends its publishable key, a timestamp, a nonce and
 *       an HMAC-SHA256, keyed with its secret, over all of them plus the method, the path and the body's SHA-256.
 *       The secret never travels; a captured request can't be changed (the signature breaks), sent late (outside the
 *       window) or sent again (the nonce is taken).</li>
 * </ul>
 * The card iframe's {@code POST /v1/tokens} carries only the publishable key, as a browser can't keep a secret.
 * Every request passes through here, routed or not: the services trust {@code X-Merchant-Id}, so no request may reach
 * them with one the gateway didn't set.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
class MerchantAuth extends OncePerRequestFilter {

    private static final int MAX_BODY = 64 * 1024;

    private final GatewayProperties properties;
    private final Credentials credentials;
    private final NonceStore nonces;
    private final InstantSource clock;
    private final List<ExchangeObserver> observers;

    MerchantAuth(GatewayProperties properties, Credentials credentials, NonceStore nonces, InstantSource clock,
                 List<ExchangeObserver> observers) {
        this.properties = properties;
        this.credentials = credentials;
        this.nonces = nonces;
        this.clock = clock;
        this.observers = observers;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        var body = request.getInputStream().readNBytes(MAX_BODY + 1);
        if (body.length > MAX_BODY) {
            reject(response, 413, "request body too large");
            return;
        }
        var path = request.getRequestURI();
        // This filter reads the raw path; the routes match a decoded one with ";params" dropped. Any spelling where
        // the two could differ (/%761/..., /v1;x/..., //v1/..., /./, /../) is refused rather than interpreted, so the
        // filter can't be skipped by a path that still reaches a route.
        if (path.contains("%") || path.contains(";") || path.contains("//") || path.contains("/.")) {
            reject(response, 400, "path not in canonical form");
            return;
        }
        observers.forEach(o -> o.request(request.getMethod(), path, body));
        if (!path.startsWith("/v1/") || path.startsWith("/v1/elements/")) {
            // Not the API (actuator, unrouted) or public (the iframe and its key): no merchant, and whatever the
            // client sent as X-Merchant-Id is dropped all the same.
            chain.doFilter(new CachedBodyRequest(request, body, null), response);
            return;
        }
        Optional<String> merchant;
        try {
            merchant = path.equals("/v1/tokens")
                    ? publishable(request)
                    : switch (properties.auth()) {
                        case API_KEY -> apiKey(request);
                        case SIGNED -> signed(request, body);
                    };
        } catch (Rejected e) {
            reject(response, 401, e.getMessage());
            return;
        }
        if (merchant.isEmpty()) {
            reject(response, 401, "unknown or missing key");
            return;
        }
        chain.doFilter(new CachedBodyRequest(request, body, merchant.get()), response);
    }

    private Optional<String> publishable(HttpServletRequest request) {
        var key = bearer(request);
        if (key == null || !key.startsWith("pk_")) {
            return Optional.empty();
        }
        return credentials.byPublishableKey(key).map(Credential::merchantId);
    }

    private Optional<String> apiKey(HttpServletRequest request) {
        var key = bearer(request);
        if (key == null || !key.startsWith("sk_")) {
            return Optional.empty();
        }
        return credentials.byApiKeyHash(sha256(key.getBytes(StandardCharsets.UTF_8))).map(Credential::merchantId);
    }

    /**
     * Checks, in order: a known key, a valid signature (before anything is stored, so a forger can't use up
     * nonces), a timestamp within the window, and a nonce not seen in it.
     */
    private Optional<String> signed(HttpServletRequest request, byte[] body) {
        var key = request.getHeader("X-Api-Key");
        var timestamp = request.getHeader("X-Timestamp");
        var nonce = request.getHeader("X-Nonce");
        var signature = request.getHeader("X-Signature");
        if (key == null || timestamp == null || nonce == null || signature == null) {
            throw new Rejected("signed requests need X-Api-Key, X-Timestamp, X-Nonce and X-Signature");
        }
        var credential = credentials.byPublishableKey(key).orElseThrow(() -> new Rejected("unknown key"));
        var target = request.getRequestURI() + (request.getQueryString() == null ? "" : "?" + request.getQueryString());
        var expected = "v1=" + Signatures.sign(credential.secretKey(), timestamp, nonce, request.getMethod(), target, body);
        if (!MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8), signature.getBytes(StandardCharsets.UTF_8))) {
            throw new Rejected("signature does not match the request");
        }
        long sent;
        try {
            sent = Long.parseLong(timestamp);
        } catch (NumberFormatException e) {
            throw new Rejected("X-Timestamp must be epoch seconds");
        }
        var window = properties.signatureWindow();
        if (Math.abs(clock.instant().getEpochSecond() - sent) > window.toSeconds()) {
            throw new Rejected("timestamp outside the " + window.toMinutes() + "-minute window");
        }
        // Kept for twice the window: a timestamp can be up to one window early or late.
        if (!nonces.firstUse(key, nonce, window.multipliedBy(2).plus(Duration.ofSeconds(1)))) {
            throw new Rejected("nonce already used");
        }
        return Optional.of(credential.merchantId());
    }

    private static String bearer(HttpServletRequest request) {
        var header = request.getHeader("Authorization");
        return header != null && header.startsWith("Bearer ") ? header.substring(7).trim() : null;
    }

    private static void reject(HttpServletResponse response, int status, String message) throws IOException {
        response.setStatus(status);
        response.setContentType("application/json");
        response.getWriter().write("{\"error\":{\"type\":\"authentication_error\",\"message\":\"" + message + "\"}}");
    }

    static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private static final class Rejected extends RuntimeException {
        Rejected(String message) {
            super(message, null, false, false);
        }
    }

    /** The signing scheme, shared with merchants' client code (the merchant stand-in has its own copy). */
    static final class Signatures {

        private Signatures() {
        }

        /** Hex HMAC-SHA256 over {@code timestamp \n nonce \n METHOD \n path?query \n sha256(body)}. */
        static String sign(String secret, String timestamp, String nonce, String method, String target, byte[] body) {
            var canonical = String.join("\n", timestamp, nonce, method, target, sha256(body));
            try {
                var mac = Mac.getInstance("HmacSHA256");
                mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
                return HexFormat.of().formatHex(mac.doFinal(canonical.getBytes(StandardCharsets.UTF_8)));
            } catch (GeneralSecurityException e) {
                throw new IllegalStateException(e);
            }
        }
    }
}
