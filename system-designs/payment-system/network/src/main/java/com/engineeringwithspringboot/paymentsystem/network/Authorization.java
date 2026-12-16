package com.engineeringwithspringboot.paymentsystem.network;

import java.time.Instant;

/**
 * One authorization as the network records it, under the acquirer's reference (our transaction id). {@code order} is
 * the merchant's order reference the request carried (our PaymentIntent id): what tells two charges for one purchase
 * apart from two purchases.
 */
public record Authorization(String reference, String order, String merchant, String last4, long amount,
                            String currency, Status status, String authCode, String declineCode, Instant at) {

    public enum Status { APPROVED, DECLINED, REVERSED }

    Authorization reversed() {
        return new Authorization(reference, order, merchant, last4, amount, currency, Status.REVERSED, authCode,
                declineCode, at);
    }
}
