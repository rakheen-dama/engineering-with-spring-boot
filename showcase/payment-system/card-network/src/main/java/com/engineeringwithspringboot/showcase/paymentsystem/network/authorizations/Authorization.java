package com.engineeringwithspringboot.showcase.paymentsystem.network.authorizations;

import java.time.Instant;

/** One authorization as the network recorded it. {@code status}: approved, declined or reversed. */
public record Authorization(String reference, String order, String merchant, String last4, Long amount, String currency,
                            String status, String authCode, String declineCode, Instant at) {
}
