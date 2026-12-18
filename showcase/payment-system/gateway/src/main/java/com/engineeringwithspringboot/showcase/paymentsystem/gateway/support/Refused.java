package com.engineeringwithspringboot.showcase.paymentsystem.gateway.support;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;

/**
 * "No, and here is why": a request the rules turn down. Thrown inside the transaction, so whatever the request had
 * already written rolls back with it. Answered as a ProblemDetail whose {@code code} clients act on
 * (contracts/README.md, "Error codes"). It is an ordinary outcome, so it carries no stack trace.
 */
public class Refused extends RuntimeException {

    public enum Code {
        BAD_CREDENTIALS(HttpStatus.UNAUTHORIZED, "Wrong username or password"),
        TOO_MANY_ATTEMPTS(HttpStatus.TOO_MANY_REQUESTS, "Too many sign-in attempts"),
        NOT_SIGNED_IN(HttpStatus.UNAUTHORIZED, "Not signed in"),
        WRONG_ROLE(HttpStatus.FORBIDDEN, "Not for this account"),
        CSRF(HttpStatus.FORBIDDEN, "CSRF token missing or wrong"),
        SIGNATURE_MISSING(HttpStatus.UNAUTHORIZED, "Request not signed"),
        KEY_UNKNOWN(HttpStatus.UNAUTHORIZED, "Unknown key"),
        SIGNATURE_MISMATCH(HttpStatus.UNAUTHORIZED, "Signature mismatch"),
        TIMESTAMP_OUTSIDE_WINDOW(HttpStatus.UNAUTHORIZED, "Timestamp outside the window"),
        NONCE_REUSED(HttpStatus.UNAUTHORIZED, "Nonce already used"),
        AUTH_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "Can't check who is calling");

        private final HttpStatus status;
        private final String title;

        Code(HttpStatus status, String title) {
            this.status = status;
            this.title = title;
        }

        public HttpStatus status() {
            return status;
        }

        public String title() {
            return title;
        }

        /** As the API says it, e.g. {@code idempotency-key-reused}. */
        public String key() {
            return name().toLowerCase().replace('_', '-');
        }
    }

    private final Code code;
    private final Map<String, Object> properties = new LinkedHashMap<>();

    public Refused(Code code, String detail) {
        super(detail, null, false, false);
        this.code = code;
    }

    /** An extra field of the ProblemDetail. */
    public Refused with(String name, Object value) {
        properties.put(name, value);
        return this;
    }

    public Refused because(Fact... facts) {
        return with("facts", List.of(facts));
    }

    public Code code() {
        return code;
    }

    public Map<String, Object> properties() {
        return properties;
    }
}
