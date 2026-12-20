package com.engineeringwithspringboot.showcase.strava.live.support;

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
        NOT_YOURS(HttpStatus.FORBIDDEN, "Only the athlete themself may do this."),
        NOT_FOUND(HttpStatus.NOT_FOUND, "There is nothing here."),
        NOT_LIVE(HttpStatus.NOT_FOUND, "Not out right now."),
        METHOD_NOT_ALLOWED(HttpStatus.METHOD_NOT_ALLOWED, "This can't be done here."),
        BODY_TOO_LARGE(HttpStatus.CONTENT_TOO_LARGE, "The request is too large."),
        UNSUPPORTED_MEDIA_TYPE(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "Send JSON."),
        HEADERS_TOO_LARGE(HttpStatus.REQUEST_HEADER_FIELDS_TOO_LARGE, "The request's headers are too large."),
        UNEXPECTED(HttpStatus.INTERNAL_SERVER_ERROR, "Something went wrong on our side."),
        BUSY(HttpStatus.SERVICE_UNAVAILABLE, "Too much at once. Try again shortly."),
        LIVE_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "Following isn't available right now."),
        BEING_REBUILT(HttpStatus.SERVICE_UNAVAILABLE, "This is being put together again. Try again in a moment.");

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

        /** As the API says it, e.g. {@code not-live}. */
        public String key() {
            return name().toLowerCase(Locale.ROOT).replace('_', '-');
        }

        /** Seconds, for every 503; else 0. */
        public int retryAfter() {
            return status != HttpStatus.SERVICE_UNAVAILABLE ? 0 : this == BEING_REBUILT ? 2 : 1;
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
