package com.engineeringwithspringboot.showcase.digitalwallet.wallet.support;

public class NotFound extends RuntimeException {

    public NotFound(String message) {
        super(message, null, false, false);
    }
}
