package com.engineeringwithspringboot.showcase.digitalwallet.outside.support;

public class NotFound extends RuntimeException {

    public NotFound(String message) {
        super(message, null, false, false);
    }
}
