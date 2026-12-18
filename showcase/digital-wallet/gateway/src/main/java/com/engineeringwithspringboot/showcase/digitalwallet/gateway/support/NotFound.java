package com.engineeringwithspringboot.showcase.digitalwallet.gateway.support;

public class NotFound extends RuntimeException {

    public NotFound(String message) {
        super(message, null, false, false);
    }
}
