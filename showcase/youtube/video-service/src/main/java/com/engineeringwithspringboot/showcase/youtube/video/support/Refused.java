package com.engineeringwithspringboot.showcase.youtube.video.support;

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
        MAKERS_ONLY(HttpStatus.FORBIDDEN, "For makers only"),
        TOO_MANY_UNFINISHED(HttpStatus.CONFLICT, "Too many unfinished uploads"),
        DIFFERENT_FILE(HttpStatus.CONFLICT, "Not the same file"),
        PART_NOT_STORED(HttpStatus.CONFLICT, "Part not in storage"),
        PARTS_MISSING(HttpStatus.CONFLICT, "Parts missing"),
        UPLOAD_FINISHED(HttpStatus.CONFLICT, "Upload already finished"),
        CLIP_READY(HttpStatus.CONFLICT, "Clip already published"),
        CLIP_NOT_PROCESSING(HttpStatus.CONFLICT, "Clip is not being processed"),
        BUSY(HttpStatus.SERVICE_UNAVAILABLE, "Busy"),
        STORAGE_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "Storage unavailable"),
        POSITIONS_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "Positions unavailable");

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

        /** As the API says it, e.g. {@code parts-missing}. */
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
