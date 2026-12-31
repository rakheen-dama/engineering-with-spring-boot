package com.engineeringwithspringboot.showcase.uber.city.support;

import java.util.Locale;
import org.springframework.http.HttpStatus;

/** A request that is turned down, with a code that clients act on. An ordinary outcome, so it carries no stack trace. */
public class Refused extends RuntimeException {

    /** This service's part of contracts/README.md, "Error codes": status and text are the table's. */
    public enum Code {
        INVALID_REQUEST(HttpStatus.BAD_REQUEST, "Something in the request is not right."),
        PATH_NOT_PLAIN(HttpStatus.BAD_REQUEST, "This address can't be used."),
        CALLER_UNKNOWN(HttpStatus.UNAUTHORIZED, "Unknown caller."),
        CALLER_NOT_ALLOWED(HttpStatus.FORBIDDEN, "This caller may not do this."),
        NOT_FOUND(HttpStatus.NOT_FOUND, "There is nothing here."),
        METHOD_NOT_ALLOWED(HttpStatus.METHOD_NOT_ALLOWED, "This can't be done here."),
        CONCERT_RUNNING(HttpStatus.CONFLICT, "The last concert's riders aren't settled yet."),
        BODY_TOO_LARGE(HttpStatus.CONTENT_TOO_LARGE, "The request is too large."),
        UNSUPPORTED_MEDIA_TYPE(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "Send JSON."),
        HEADERS_TOO_LARGE(HttpStatus.REQUEST_HEADER_FIELDS_TOO_LARGE, "The request's headers are too large."),
        UNEXPECTED(HttpStatus.INTERNAL_SERVER_ERROR, "Something went wrong on our side."),
        BUSY(HttpStatus.SERVICE_UNAVAILABLE, "Too much at once. Try again shortly."),
        MAPS_REFUSED(HttpStatus.SERVICE_UNAVAILABLE, "The maps aren't answering."),
        PUSH_REFUSED(HttpStatus.SERVICE_UNAVAILABLE, "The push provider takes nothing right now.");

        private final HttpStatus status;
        private final String text;

        Code(HttpStatus status, String text) {
            this.status = status;
            this.text = text;
        }

        public HttpStatus status() {
            return status;
        }

        public String text() {
            return text;
        }

        /** As the API says it, e.g. {@code not-found}. */
        public String key() {
            return name().toLowerCase(Locale.ROOT).replace('_', '-');
        }

        /** Seconds, for every 503; else 0. */
        public int retryAfter() {
            return status != HttpStatus.SERVICE_UNAVAILABLE ? 0 : 1;
        }
    }

    private final Code code;

    public Refused(Code code) {
        super(code.text(), null, false, false);
        this.code = code;
    }

    public Code code() {
        return code;
    }
}
