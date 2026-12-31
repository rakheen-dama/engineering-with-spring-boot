package com.engineeringwithspringboot.showcase.topk.loaningest.support;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import org.springframework.http.HttpStatus;

/** A request that is turned down, with a code that desks act on. An ordinary outcome, so it carries no stack trace. */
public class Refused extends RuntimeException {

    /** This service's part of contracts/README.md, "Error codes": status and text are the table's. */
    public enum Code {
        INVALID_REQUEST(HttpStatus.BAD_REQUEST, "Something in the request is not right."),
        PATH_NOT_PLAIN(HttpStatus.BAD_REQUEST, "This address can't be used."),
        PASS_INVALID(HttpStatus.UNAUTHORIZED, "This desk's pass isn't valid."),
        CALLER_UNKNOWN(HttpStatus.UNAUTHORIZED, "Unknown caller."),
        CALLER_NOT_ALLOWED(HttpStatus.FORBIDDEN, "This caller may not do this."),
        DESK_BLOCKED(HttpStatus.FORBIDDEN, "This desk may not hand in loans."),
        NOT_FOUND(HttpStatus.NOT_FOUND, "There is nothing here."),
        METHOD_NOT_ALLOWED(HttpStatus.METHOD_NOT_ALLOWED, "This can't be done here."),
        BODY_TOO_LARGE(HttpStatus.CONTENT_TOO_LARGE, "The request is too large."),
        UNSUPPORTED_MEDIA_TYPE(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "Send JSON."),
        TOO_OLD(HttpStatus.UNPROCESSABLE_CONTENT, "These loans were lent more than 7 days ago. Nothing of this request was recorded."),
        CLOCK_AHEAD(HttpStatus.UNPROCESSABLE_CONTENT,
                "These loans are in the future. Check the desk's clock. Nothing of this request was recorded."),
        HEADERS_TOO_LARGE(HttpStatus.REQUEST_HEADER_FIELDS_TOO_LARGE, "The request's headers are too large."),
        UNEXPECTED(HttpStatus.INTERNAL_SERVER_ERROR, "Something went wrong on our side."),
        BUSY(HttpStatus.SERVICE_UNAVAILABLE, "Too much at once. Try again shortly."),
        NOT_RECORDED(HttpStatus.SERVICE_UNAVAILABLE,
                "The loans may not have been recorded. Hand them in again with the same key.");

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
    private final Map<String, Object> properties = new LinkedHashMap<>();

    public Refused(Code code) {
        this(code, null);
    }

    /** @param cause for the trace only */
    public Refused(Code code, Throwable cause) {
        super(code.text(), cause, false, false);
        this.code = code;
    }

    /** One more field of the answer. */
    public Refused with(String name, Object value) {
        properties.put(name, value);
        return this;
    }

    public Map<String, Object> properties() {
        return properties;
    }

    public Code code() {
        return code;
    }
}
