package com.engineeringwithspringboot.showcase.digitalwallet.notification.support;

public class NotFound extends RuntimeException {

    public NotFound(String message) {
        super(message, null, false, false);
    }
}
