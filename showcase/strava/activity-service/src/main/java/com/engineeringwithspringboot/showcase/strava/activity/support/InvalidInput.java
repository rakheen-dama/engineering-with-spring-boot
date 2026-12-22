package com.engineeringwithspringboot.showcase.strava.activity.support;

/** Input that bean validation can't judge by itself: a 400 that names the field and what was expected, never the value. */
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
