package com.engineeringwithspringboot.showcase.paymentsystem.vault.support;

public class NotFound extends RuntimeException {

    public NotFound(String message) {
        super(message, null, false, false);
    }
}
