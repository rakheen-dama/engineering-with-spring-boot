package com.engineeringwithspringboot.showcase.strava.companions.support;

import java.util.Locale;
import org.springframework.http.HttpStatus;

/** "No, and here is why", answered as a ProblemDetail whose {@code code} clients act on. An ordinary outcome: no stack trace. */
public class Refused extends RuntimeException {

    /** What this service may say, and the text people read: contracts/README.md, "Error codes". */
    public enum Code {
        INVALID_REQUEST(HttpStatus.BAD_REQUEST, "Something in the request is not right."),
        PATH_NOT_PLAIN(HttpStatus.BAD_REQUEST, "This address can't be used."),
        CALLER_UNKNOWN(HttpStatus.UNAUTHORIZED, "Unknown caller."),
        CALLER_NOT_ALLOWED(HttpStatus.FORBIDDEN, "This caller may not do this."),
        NOT_FOUND(HttpStatus.NOT_FOUND, "There is nothing here."),
        METHOD_NOT_ALLOWED(HttpStatus.METHOD_NOT_ALLOWED, "This can't be done here."),
        ALREADY_OUT(HttpStatus.CONFLICT, "Already out."),
        BODY_TOO_LARGE(HttpStatus.CONTENT_TOO_LARGE, "The request is too large."),
        UNSUPPORTED_MEDIA_TYPE(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "Send JSON."),
        HEADERS_TOO_LARGE(HttpStatus.REQUEST_HEADER_FIELDS_TOO_LARGE, "The request's headers are too large."),
        UNEXPECTED(HttpStatus.INTERNAL_SERVER_ERROR, "Something went wrong on our side."),
        BUSY(HttpStatus.SERVICE_UNAVAILABLE, "Too much at once. Try again shortly.");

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

        /** As the API says it, e.g. {@code already-out}. */
        public String key() {
            return name().toLowerCase(Locale.ROOT).replace('_', '-');
        }

        /** The code a bare status stands for. */
        public static Code of(int status) {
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
