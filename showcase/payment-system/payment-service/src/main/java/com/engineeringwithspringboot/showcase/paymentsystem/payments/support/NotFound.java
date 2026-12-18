package com.engineeringwithspringboot.showcase.paymentsystem.payments.support;

public class NotFound extends RuntimeException {

    public NotFound(String message) {
        super(message, null, false, false);
    }
}
