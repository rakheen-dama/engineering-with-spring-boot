package com.engineeringwithspringboot.showcase.scalingreads.app.support;

import org.springframework.http.HttpStatus;

/**
 * "No, and here is why": a request the rules turn down. Answered as a ProblemDetail whose {@code code} the UI acts on.
 * An ordinary outcome, so it carries no stack trace.
 */
public class Refused extends RuntimeException {

    public enum Code {
        SKU_TAKEN(HttpStatus.CONFLICT, "SKU taken");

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

        /** As the API says it: {@code sku-taken}. */
        public String key() {
            return name().toLowerCase().replace('_', '-');
        }
    }

    private final Code code;

    public Refused(Code code, String detail) {
        super(detail, null, false, false);
        this.code = code;
    }

    public Code code() {
        return code;
    }
}
