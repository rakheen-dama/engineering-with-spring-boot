package com.engineeringwithspringboot.showcase.scalingreads.app.support;

public class NotFound extends RuntimeException {

    public NotFound(String message) {
        super(message, null, false, false);
    }
}
