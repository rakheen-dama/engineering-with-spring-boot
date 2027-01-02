package com.engineeringwithspringboot.showcase.instagram.processing.support;

/** Input that isn't right: a 400 that names the field and what was expected, never what was sent. */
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
