package com.engineeringwithspringboot.showcase.paymentsystem.gateway.auth;

import com.engineeringwithspringboot.showcase.paymentsystem.gateway.support.Refused;
import com.engineeringwithspringboot.showcase.paymentsystem.gateway.support.Refused.Code;
import com.engineeringwithspringboot.showcase.paymentsystem.gateway.web.BodyLimit;
import com.engineeringwithspringboot.showcase.paymentsystem.gateway.web.Problems;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Duration;
import java.time.InstantSource;
import java.util.Collections;
import java.util.List;
import java.util.regex.Pattern;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * The login of {@code /v1}: the request's signature, checked in the order of contracts/signing.md, or on
 * {@code /v1/tokens}, which a customer's browser calls, the publishable key alone. The nonce comes last, so only a
 * correctly signed request can use one up. The path and the body's size were checked before ({@code PlainPaths},
 * {@code BodyLimit}). It never looks at a session.
 */
public class SignedRequests extends OncePerRequestFilter {

    private static final String TOKENS = "/v1/tokens";
    private static final Pattern KEY = Pattern.compile("pk_[0-9A-Za-z_]{1,100}");
    private static final Pattern TIMESTAMP = Pattern.compile("[0-9]{1,12}");
    private static final Pattern NONCE = Pattern.compile("[0-9A-Za-z_-]{8,64}");
    private static final Pattern SIGNATURE = Pattern.compile("v1=[0-9a-f]{64}");

    private final SigningKeys keys;
    private final Nonces nonces;
    private final Duration window;
    private final InstantSource clock;

    SignedRequests(SigningKeys keys, Nonces nonces, Duration window, InstantSource clock) {
        this.keys = keys;
        this.nonces = nonces;
        this.window = window;
        this.clock = clock;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Caller caller;
        try {
            caller = TOKENS.equals(request.getRequestURI()) ? byPublishableKey(request) : bySignature(request);
        } catch (Refused refusal) {
            Problems.write(response, refusal);
            return;
        }
        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(caller, null, List.of()));
        SecurityContextHolder.setContext(context);
        chain.doFilter(request, response);
    }

    private Caller byPublishableKey(HttpServletRequest request) {
        var headers = Collections.list(request.getHeaders("Authorization"));
        var key = headers.size() == 1 && headers.getFirst().startsWith("Bearer ") ? headers.getFirst().substring(7) : "";
        if (!KEY.matcher(key).matches()) {
            throw new Refused(Code.KEY_UNKNOWN, "send the publishable key as Authorization: Bearer pk_...");
        }
        return Caller.merchant(lookUp(key).merchantId());
    }

    private Caller bySignature(HttpServletRequest request) {
        var publishableKey = header(request, "X-Api-Key", KEY);
        var timestamp = header(request, "X-Timestamp", TIMESTAMP);
        var nonce = header(request, "X-Nonce", NONCE);
        var signature = header(request, "X-Signature", SIGNATURE);
        var signed = new RequestSignature(timestamp, nonce, request.getMethod(), target(request),
                idempotencyKey(request), BodyLimit.body(request));

        var key = lookUp(publishableKey);
        if (!signed.matches(signature, key.secretKey())) {
            throw new Refused(Code.SIGNATURE_MISMATCH, "the signature doesn't match the request");
        }
        if (Math.abs(clock.instant().getEpochSecond() - Long.parseLong(timestamp)) > window.toSeconds()) {
            throw new Refused(Code.TIMESTAMP_OUTSIDE_WINDOW,
                    "X-Timestamp is more than " + window.toSeconds() + " s from the time here");
        }
        // Twice the window: a timestamp may be a window ahead, and then be good for a window more.
        if (!nonces.firstUse(publishableKey, nonce, window.multipliedBy(2).plusSeconds(1))) {
            throw new Refused(Code.NONCE_REUSED, "X-Nonce was used before: sign again with a new one");
        }
        return Caller.merchant(key.merchantId());
    }

    private SigningKeys.SigningKey lookUp(String publishableKey) {
        return keys.of(publishableKey)
                .orElseThrow(() -> new Refused(Code.KEY_UNKNOWN, "no merchant has this publishable key"));
    }

    private static String header(HttpServletRequest request, String name, Pattern shape) {
        var values = Collections.list(request.getHeaders(name));
        if (values.size() != 1 || !shape.matcher(values.getFirst()).matches()) {
            throw new Refused(Code.SIGNATURE_MISSING, name + " is missing, repeated or malformed");
        }
        return values.getFirst();
    }

    /** Signed as an empty line when it isn't sent. Two of them can't be: which one counts would be anyone's guess. */
    private static String idempotencyKey(HttpServletRequest request) {
        var values = Collections.list(request.getHeaders("Idempotency-Key"));
        if (values.size() > 1) {
            throw new Refused(Code.SIGNATURE_MISSING, "Idempotency-Key is repeated");
        }
        return values.isEmpty() ? "" : values.getFirst();
    }

    private static String target(HttpServletRequest request) {
        var query = request.getQueryString();
        return query == null ? request.getRequestURI() : request.getRequestURI() + "?" + query;
    }
}
