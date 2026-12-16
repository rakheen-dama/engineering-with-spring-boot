package com.engineeringwithspringboot.paymentsystem.payments.intent;

import java.time.Instant;

/**
 * One attempt to move money for an intent (a charge). Its id is the reference the card network knows it by.
 * {@code pending} until the network answers; then {@code succeeded} or {@code failed}; {@code unknown} when we
 * couldn't tell (episode 7).
 */
public record Transaction(String id, String paymentIntentId, String merchantId, String type, long amount,
                          String currency, String status, String cardToken, String cardLast4, String authCode,
                          String declineCode, String resolvedBy, String traceparent, Instant createdAt,
                          Instant updatedAt) {

    public static final String PENDING = "pending";
    public static final String SUCCEEDED = "succeeded";
    public static final String FAILED = "failed";
    public static final String UNKNOWN = "unknown";

    public boolean isFinal() {
        return SUCCEEDED.equals(status) || FAILED.equals(status);
    }
}
