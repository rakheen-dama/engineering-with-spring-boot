package com.engineeringwithspringboot.showcase.paymentsystem.payments.charges;

/**
 * How an attempt ended, and who says so.
 *
 * @param status     {@code succeeded} or {@code failed}
 * @param resolvedBy {@code network}, {@code vault}, {@code inquiry} or {@code settlement}
 */
public record Verdict(String status, String resolvedBy, String cardBrand, String cardLast4, Integer cardErasedMs,
                      String authCode, String declineCode) {

    /** From reconciliation-service, which knows no more of the card than its last digits. */
    public static Verdict from(String resolvedBy, String status, String cardLast4, String authCode, String declineCode) {
        boolean succeeded = status.equals(Transaction.SUCCEEDED);
        return new Verdict(status, resolvedBy, null, cardLast4, null,
                succeeded ? authCode : null, succeeded ? null : declineCode);
    }

    static Verdict succeeded(Outcome.Approved approved) {
        return of(Transaction.SUCCEEDED, "network", approved.card(), approved.cardErasedMs(), approved.authCode(), null);
    }

    static Verdict failed(Outcome.Declined declined) {
        return of(Transaction.FAILED, "network", declined.card(), declined.cardErasedMs(), null, declined.code());
    }

    static Verdict failed(Outcome.TokenUnusable refused) {
        return of(Transaction.FAILED, "vault", refused.card(), null, null, "invalid_payment_method");
    }

    private static Verdict of(String status, String resolvedBy, Outcome.Card card, Integer erasedMs, String authCode,
                              String declineCode) {
        return new Verdict(status, resolvedBy, card == null ? null : card.brand(), card == null ? null : card.last4(),
                erasedMs, authCode, declineCode);
    }
}
