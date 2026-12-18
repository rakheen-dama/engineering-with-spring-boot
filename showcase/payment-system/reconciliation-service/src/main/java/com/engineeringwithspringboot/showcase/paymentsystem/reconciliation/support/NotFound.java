package com.engineeringwithspringboot.showcase.paymentsystem.reconciliation.support;

public class NotFound extends RuntimeException {

    public NotFound(String message) {
        super(message, null, false, false);
    }
}
