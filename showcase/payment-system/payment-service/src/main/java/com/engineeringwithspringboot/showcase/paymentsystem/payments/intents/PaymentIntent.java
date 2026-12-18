package com.engineeringwithspringboot.showcase.paymentsystem.payments.intents;

import java.time.Instant;

/**
 * A merchant's intention to collect {@code amount} (minor units). {@code requires_payment_method} → {@code processing}
 * → {@code succeeded}; a failed attempt sends it back, with {@code lastError}; while it awaits a card it can be canceled.
 */
public record PaymentIntent(String id, String merchantId, long amount, String currency, String description,
                            String status, String lastError, Instant createdAt, Instant updatedAt) {

    public static final String REQUIRES_PAYMENT_METHOD = "requires_payment_method";
    public static final String PROCESSING = "processing";
    public static final String SUCCEEDED = "succeeded";
    public static final String CANCELED = "canceled";
}
