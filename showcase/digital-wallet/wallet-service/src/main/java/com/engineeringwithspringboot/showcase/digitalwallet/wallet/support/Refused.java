package com.engineeringwithspringboot.showcase.digitalwallet.wallet.support;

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
        PERSON_UNKNOWN(HttpStatus.UNAUTHORIZED, "No such person"),
        WRONG_ROLE(HttpStatus.FORBIDDEN, "Not for this account"),
        HANDLE_TAKEN(HttpStatus.CONFLICT, "Handle taken"),
        PAYEE_UNKNOWN(HttpStatus.UNPROCESSABLE_CONTENT, "Nobody has this handle"),
        PAYEE_IS_PAYER(HttpStatus.UNPROCESSABLE_CONTENT, "Can't pay yourself"),
        INSUFFICIENT_FUNDS(HttpStatus.UNPROCESSABLE_CONTENT, "Not enough money"),
        IDEMPOTENCY_KEY_REUSED(HttpStatus.UNPROCESSABLE_CONTENT, "Idempotency key reused"),
        MOVEMENT_RECORDED(HttpStatus.CONFLICT, "Already recorded"),
        CASH_OUT_NOT_HELD(HttpStatus.CONFLICT, "Cash-out not on hold"),
        CASH_OUT_NOT_PAID(HttpStatus.CONFLICT, "Cash-out not paid"),
        CHECK_RUNNING(HttpStatus.CONFLICT, "Check already running");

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
