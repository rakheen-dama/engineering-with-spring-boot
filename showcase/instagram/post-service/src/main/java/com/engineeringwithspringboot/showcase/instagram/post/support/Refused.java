package com.engineeringwithspringboot.showcase.instagram.post.support;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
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
        TOO_MANY_DRAFTS(HttpStatus.CONFLICT, "You have 10 unfinished uploads. Finish or discard one first."),
        DIFFERENT_FILE(HttpStatus.CONFLICT, "This isn't the same file."),
        PART_NOT_STORED(HttpStatus.CONFLICT, "This part didn't arrive whole. Send it again."),
        PARTS_MISSING(HttpStatus.CONFLICT, "Some parts haven't arrived yet."),
        DRAFT_FINISHED(HttpStatus.CONFLICT, "This upload is finished already."),
        DRAFT_CLOSED(HttpStatus.CONFLICT, "This draft is closed."),
        DRAFT_NOT_UPLOADED(HttpStatus.CONFLICT, "This draft's file isn't complete."),
        BODY_TOO_LARGE(HttpStatus.CONTENT_TOO_LARGE, "The request is too large."),
        UNSUPPORTED_MEDIA_TYPE(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "Send JSON."),
        HEADERS_TOO_LARGE(HttpStatus.REQUEST_HEADER_FIELDS_TOO_LARGE, "The request's headers are too large."),
        UNEXPECTED(HttpStatus.INTERNAL_SERVER_ERROR, "Something went wrong on our side."),
        BUSY(HttpStatus.SERVICE_UNAVAILABLE, "Too much at once. Try again shortly."),
        DATABASE_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "The database isn't answering. Try again shortly."),
        STORAGE_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "Storage isn't answering. Try again shortly.");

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
        super(code.text(), null, false, false);
        this.code = code;
    }

    /** An extra field of the ProblemDetail, e.g. {@code missing}. */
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
