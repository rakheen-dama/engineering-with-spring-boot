package com.engineeringwithspringboot.dynamodb.support;

/** The item a request names doesn't exist (an event never opened, a business never created). Answered with 404. */
public class NotFound extends RuntimeException {

    public NotFound(String what) {
        super(what + " not found");
    }
}
