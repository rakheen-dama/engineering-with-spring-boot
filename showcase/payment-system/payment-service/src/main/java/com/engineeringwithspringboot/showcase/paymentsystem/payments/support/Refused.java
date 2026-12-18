package com.engineeringwithspringboot.showcase.paymentsystem.payments.support;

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
        IDEMPOTENCY_KEY_REUSED(HttpStatus.UNPROCESSABLE_CONTENT, "Idempotency key reused"),
        IDEMPOTENCY_KEY_IN_USE(HttpStatus.CONFLICT, "Idempotency key in use"),
        PAYMENT_NOT_AWAITING_CARD(HttpStatus.CONFLICT, "Payment not awaiting a card"),
        PAYMENT_NOT_CANCELABLE(HttpStatus.CONFLICT, "Payment can't be canceled"),
        TRANSACTION_SETTLED_DIFFERENTLY(HttpStatus.CONFLICT, "Settled differently");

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
