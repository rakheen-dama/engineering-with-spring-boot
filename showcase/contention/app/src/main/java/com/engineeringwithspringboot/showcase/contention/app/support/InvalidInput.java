package com.engineeringwithspringboot.showcase.contention.app.support;

/** Input that bean validation can't judge by itself (two fields together, or against the event's own seats): a 400. */
public class InvalidInput extends RuntimeException {

    private final String field;

    public InvalidInput(String field, String message) {
        super(message, null, false, false);
        this.field = field;
    }

    public String field() {
        return field;
    }
}
