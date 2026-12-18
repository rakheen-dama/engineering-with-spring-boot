package com.engineeringwithspringboot.showcase.digitalwallet.funding.methods;

import java.time.Instant;

/** A linked card or bank. {@code networkId} is the network's name for it, ours to use and nobody's to see. */
public record PaymentMethod(String id, String networkId, String kind, String brand, String last4, Instant createdAt) {

    public static final String CARD = "card";
    public static final String BANK = "bank";

    /** As the API shows it. */
    public record View(String id, String kind, String brand, String last4, Instant createdAt) {
    }

    public View view() {
        return new View(id, kind, brand, last4, createdAt);
    }
}
