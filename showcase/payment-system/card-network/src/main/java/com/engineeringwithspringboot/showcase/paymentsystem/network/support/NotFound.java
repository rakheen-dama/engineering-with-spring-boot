package com.engineeringwithspringboot.showcase.paymentsystem.network.support;

public class NotFound extends RuntimeException {

    public NotFound(String message) {
        super(message, null, false, false);
    }
}
