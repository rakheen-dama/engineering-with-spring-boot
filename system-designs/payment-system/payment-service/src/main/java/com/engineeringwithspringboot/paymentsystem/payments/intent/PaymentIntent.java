package com.engineeringwithspringboot.paymentsystem.payments.intent;

import java.time.Instant;

/**
 * A merchant's intention to collect {@code amount} (minor units) from a customer. Its status follows Stripe's:
 * {@code requires_payment_method} → {@code processing} → {@code succeeded}; a failed attempt sends it back to
 * {@code requires_payment_method} with {@code lastError}. Stripe uses {@code processing} for asynchronous methods;
 * here it also covers a card charge in flight or with an unknown outcome (README).
 */
public record PaymentIntent(String id, String merchantId, long amount, String currency, String description,
                            String status, String lastError, Instant createdAt, Instant updatedAt) {

    public static final String REQUIRES_PAYMENT_METHOD = "requires_payment_method";
    public static final String PROCESSING = "processing";
    public static final String SUCCEEDED = "succeeded";
    public static final String CANCELED = "canceled";
}
