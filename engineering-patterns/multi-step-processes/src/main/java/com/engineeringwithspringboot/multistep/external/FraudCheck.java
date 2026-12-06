package com.engineeringwithspringboot.multistep.external;

import org.springframework.stereotype.Component;

/** Episode 8: the compliance step added to a workflow that is already running. Read-only, so naturally idempotent. */
@Component
public class FraudCheck {

    /** Orders above this are refused (in cents: $10,000). */
    public static final long LIMIT_CENTS = 1_000_000;

    public void screen(long orderId, long amountCents) {
        if (amountCents > LIMIT_CENTS) {
            throw new PermanentFailure("order %d refused by fraud screening".formatted(orderId));
        }
    }
}
