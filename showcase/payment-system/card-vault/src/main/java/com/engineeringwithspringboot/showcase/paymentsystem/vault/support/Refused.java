package com.engineeringwithspringboot.showcase.paymentsystem.vault.support;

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
        CARD_INVALID(HttpStatus.UNPROCESSABLE_CONTENT, "Card invalid"),
        CARD_UNREADABLE(HttpStatus.BAD_REQUEST, "Encrypted card unreadable"),
        CARD_TOO_OLD(HttpStatus.BAD_REQUEST, "Encrypted card too old"),
        TOKEN_UNUSABLE(HttpStatus.UNPROCESSABLE_CONTENT, "Token unusable"),
        PARENT_NOT_ALLOWED(HttpStatus.BAD_REQUEST, "Page not allowed to embed the card fields"),
        NETWORK_NO_ANSWER(HttpStatus.GATEWAY_TIMEOUT, "No answer from the card network");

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
