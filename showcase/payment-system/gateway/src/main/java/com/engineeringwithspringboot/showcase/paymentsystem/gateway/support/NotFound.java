package com.engineeringwithspringboot.showcase.paymentsystem.gateway.support;

public class NotFound extends RuntimeException {

    public NotFound(String message) {
        super(message, null, false, false);
    }
}
