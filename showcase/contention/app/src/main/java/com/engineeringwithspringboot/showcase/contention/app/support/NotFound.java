package com.engineeringwithspringboot.showcase.contention.app.support;

public class NotFound extends RuntimeException {

    public NotFound(String message) {
        super(message, null, false, false);
    }
}
