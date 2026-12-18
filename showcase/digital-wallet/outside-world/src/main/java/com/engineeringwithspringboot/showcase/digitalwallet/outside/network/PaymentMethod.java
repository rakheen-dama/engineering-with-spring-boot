package com.engineeringwithspringboot.showcase.digitalwallet.outside.network;

import java.util.Arrays;
import java.util.Optional;

/** The network's test cards and bank. Its own form would hand out the tokens; nobody ever types a number here. */
public enum PaymentMethod {

    WORKING_CARD("test-card", "npm_test_card", true, "Visa", "4242"),
    DECLINED_CARD("test-card-declined", "npm_test_card_declined", true, "Visa", "0002"),
    BANK("test-bank", "npm_test_bank", false, "Test Bank", "6789");

    private final String token;
    private final String id;
    private final boolean card;
    private final String brand;
    private final String last4;

    PaymentMethod(String token, String id, boolean card, String brand, String last4) {
        this.token = token;
        this.id = id;
        this.card = card;
        this.brand = brand;
        this.last4 = last4;
    }

    public static Optional<PaymentMethod> ofToken(String token) {
        return Arrays.stream(values()).filter(m -> m.token.equals(token)).findFirst();
    }

    static Optional<PaymentMethod> ofId(String id) {
        return Arrays.stream(values()).filter(m -> m.id.equals(id)).findFirst();
    }

    public String id() {
        return id;
    }

    public boolean card() {
        return card;
    }

    public String brand() {
        return brand;
    }

    public String last4() {
        return last4;
    }
}
