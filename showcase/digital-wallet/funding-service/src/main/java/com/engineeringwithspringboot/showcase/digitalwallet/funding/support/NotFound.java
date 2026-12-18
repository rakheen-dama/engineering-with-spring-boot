package com.engineeringwithspringboot.showcase.digitalwallet.funding.support;

public class NotFound extends RuntimeException {

    public NotFound(String message) {
        super(message, null, false, false);
    }
}
