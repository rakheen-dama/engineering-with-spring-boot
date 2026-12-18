package com.engineeringwithspringboot.showcase.paymentsystem.payments.charges;

/** What came of asking card-vault to authorize an attempt. {@code card} is null when the vault didn't say. */
public sealed interface Outcome {

    record Card(String brand, String last4) {
    }

    Card card();

    record Approved(Card card, String authCode, Integer cardErasedMs) implements Outcome {
    }

    /** By the network. */
    record Declined(Card card, String code, Integer cardErasedMs) implements Outcome {
    }

    /** The vault refused the token, and says the network was not asked. */
    record TokenUnusable(Card card) implements Outcome {
    }

    /** The network may or may not have charged. */
    record NoAnswer(Card card) implements Outcome {
    }
}
