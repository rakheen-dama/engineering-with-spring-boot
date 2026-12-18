package com.engineeringwithspringboot.showcase.digitalwallet.funding.support;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.http.HttpStatus;

/**
 * "No, and here is why": a request the rules turn down. Thrown inside the transaction, so whatever the request had
 * already written rolls back with it. Answered as a ProblemDetail whose {@code code} clients act on
 * (contracts/README.md, "Error codes"). It is an ordinary outcome, so it carries no stack trace.
 */
public class Refused extends RuntimeException {

    public enum Code {
        WRONG_ROLE(HttpStatus.FORBIDDEN, "Not for this account"),
        PERSON_UNKNOWN(HttpStatus.UNAUTHORIZED, "No such person"),
        PAYMENT_METHOD_UNUSABLE(HttpStatus.UNPROCESSABLE_CONTENT, "Payment method can't be used"),
        INSUFFICIENT_FUNDS(HttpStatus.UNPROCESSABLE_CONTENT, "Not enough money"),
        IDEMPOTENCY_KEY_REUSED(HttpStatus.UNPROCESSABLE_CONTENT, "Idempotency key reused"),
        SIGNATURE_INVALID(HttpStatus.BAD_REQUEST, "Signature invalid"),
        CHECK_RUNNING(HttpStatus.CONFLICT, "Check already running"),
        WALLET_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "Wallet unavailable"),
        NETWORK_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "Payment network unavailable");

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
            return name().toLowerCase(Locale.ROOT).replace('_', '-');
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
