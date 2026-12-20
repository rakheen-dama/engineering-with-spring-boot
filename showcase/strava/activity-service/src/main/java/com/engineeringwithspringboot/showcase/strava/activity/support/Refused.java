package com.engineeringwithspringboot.showcase.strava.activity.support;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import org.springframework.http.HttpStatus;

/**
 * "No, and here is why". Thrown inside the transaction, so whatever the request had already written rolls back with it. An
 * ordinary outcome, so it carries no stack trace.
 */
public class Refused extends RuntimeException {

    /** Every error this service answers, with the text people read (contracts/README.md, "Error codes"). */
    public enum Code {
        INVALID_REQUEST(HttpStatus.BAD_REQUEST, "Something in the request is not right."),
        PATH_NOT_PLAIN(HttpStatus.BAD_REQUEST, "This address can't be used."),
        PERSON_UNKNOWN(HttpStatus.UNAUTHORIZED, "Nobody has this name here yet."),
        CALLER_UNKNOWN(HttpStatus.UNAUTHORIZED, "Unknown caller."),
        CALLER_NOT_ALLOWED(HttpStatus.FORBIDDEN, "This caller may not do this."),
        NOT_YOURS(HttpStatus.FORBIDDEN, "Only the athlete themself may do this."),
        NOT_FOUND(HttpStatus.NOT_FOUND, "There is nothing here."),
        METHOD_NOT_ALLOWED(HttpStatus.METHOD_NOT_ALLOWED, "This can't be done here."),
        POINTS_MISSING(HttpStatus.CONFLICT, "Some points of this activity never arrived."),
        BODY_TOO_LARGE(HttpStatus.CONTENT_TOO_LARGE, "The request is too large."),
        UNSUPPORTED_MEDIA_TYPE(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "Send JSON."),
        HEADERS_TOO_LARGE(HttpStatus.REQUEST_HEADER_FIELDS_TOO_LARGE, "The request's headers are too large."),
        UNEXPECTED(HttpStatus.INTERNAL_SERVER_ERROR, "Something went wrong on our side."),
        BUSY(HttpStatus.SERVICE_UNAVAILABLE, "Too much at once. Try again shortly."),
        DATABASE_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "The database isn't answering. Try again shortly."),
        STORAGE_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "The full route can't be loaded right now.");

        private final HttpStatus status;
        private final String text;

        Code(HttpStatus status, String text) {
            this.status = status;
            this.text = text;
        }

        /** What a status stands for when the framework chose it: every answer has a code. */
        public static Code ofStatus(int status) {
            return switch (status) {
                case 404 -> NOT_FOUND;
                case 405 -> METHOD_NOT_ALLOWED;
                case 413 -> BODY_TOO_LARGE;
                case 415 -> UNSUPPORTED_MEDIA_TYPE;
                case 431 -> HEADERS_TOO_LARGE;
                case 503 -> BUSY;
                default -> status < 500 ? INVALID_REQUEST : UNEXPECTED;
            };
        }

        public HttpStatus status() {
            return status;
        }

        public String text() {
            return text;
        }

        /** As the API says it, e.g. {@code points-missing}. */
        public String key() {
            return name().toLowerCase(Locale.ROOT).replace('_', '-');
        }
    }

    private final Code code;
    private final Map<String, Object> properties = new LinkedHashMap<>();

    public Refused(Code code) {
        this(code, null);
    }

    public Refused(Code code, Throwable cause) {
        super(code.text(), cause, false, false);
        this.code = code;
    }

    /** An extra field of the ProblemDetail. */
    public Refused with(String name, Object value) {
        properties.put(name, value);
        return this;
    }

    public Code code() {
        return code;
    }

    public Map<String, Object> properties() {
        return properties;
    }
}
