package com.engineeringwithspringboot.showcase.contention.app.support;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;

/**
 * "No, and here is why": a request the rules turn down. Thrown inside the transaction, so whatever the request had
 * already written rolls back with it. Answered as a ProblemDetail whose {@code code} the UI acts on. It is an
 * ordinary outcome of a busy sale, so it carries no stack trace.
 */
public class Refused extends RuntimeException {

    public enum Code {
        SEAT_TAKEN(HttpStatus.CONFLICT, "Seat taken"),
        SOLD_OUT(HttpStatus.CONFLICT, "Sold out"),
        LIMIT_REACHED(HttpStatus.UNPROCESSABLE_CONTENT, "Limit reached"),
        HOLD_EXPIRED(HttpStatus.CONFLICT, "Hold expired"),
        HOLD_RELEASED(HttpStatus.CONFLICT, "Hold released"),
        ALREADY_PAID(HttpStatus.CONFLICT, "Already paid"),
        NOT_YOURS(HttpStatus.FORBIDDEN, "Not yours");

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

        /** As the API says it: {@code seat-taken}. */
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

    /** An extra field of the ProblemDetail, e.g. the seats that were taken. */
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
