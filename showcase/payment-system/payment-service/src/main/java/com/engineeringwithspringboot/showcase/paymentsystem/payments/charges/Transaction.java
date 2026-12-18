package com.engineeringwithspringboot.showcase.paymentsystem.payments.charges;

import java.time.Instant;

/**
 * One attempt to charge an intent. {@code pending} → {@code succeeded | failed | unknown}; {@code unknown} →
 * {@code succeeded | failed}. Its card token is spent by the one call that needs it, and isn't read again.
 *
 * @param unknownReason why it is, or once was, unknown
 * @param keyUsedAt     when the idempotency key it was made with was first used; null without one
 * @param keyReplayedAt when that key last answered a retry; null if it never did
 */
public record Transaction(String id, String paymentIntentId, String merchantId, long amount, String currency,
                          String status, String cardBrand, String cardLast4, Integer cardErasedMs, String declineCode,
                          String unknownReason, String resolvedBy, Instant createdAt, Instant updatedAt,
                          Instant keyUsedAt, Instant keyReplayedAt) {

    public static final String PENDING = "pending";
    public static final String SUCCEEDED = "succeeded";
    public static final String FAILED = "failed";
    public static final String UNKNOWN = "unknown";

    public static final String NO_ANSWER = "no_answer";
    public static final String ABANDONED = "abandoned";

    public boolean is(String status) {
        return this.status.equals(status);
    }
}
