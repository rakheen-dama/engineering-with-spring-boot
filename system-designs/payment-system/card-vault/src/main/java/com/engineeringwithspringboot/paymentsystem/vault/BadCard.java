package com.engineeringwithspringboot.paymentsystem.vault;

/** A card or token the vault can't use: answered 400 with {@code declineCode: invalid_payment_method}. */
public class BadCard extends RuntimeException {

    public BadCard(String message) {
        super(message);
    }
}
