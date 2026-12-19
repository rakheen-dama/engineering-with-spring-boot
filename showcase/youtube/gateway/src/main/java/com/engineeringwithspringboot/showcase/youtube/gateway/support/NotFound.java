package com.engineeringwithspringboot.showcase.youtube.gateway.support;

public class NotFound extends RuntimeException {

    public NotFound(String message) {
        super(message, null, false, false);
    }
}
