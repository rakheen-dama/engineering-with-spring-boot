package com.engineeringwithspringboot.showcase.digitalwallet.outside.network;

import java.time.Instant;

/**
 * A charge or a payout, as it is now.
 *
 * @param amount what was charged or paid; a charge's can differ from what was asked
 * @param status {@code processing}; then a charge {@code succeeded} or {@code failed}, a payout {@code paid},
 *               {@code failed} or, after it was paid, {@code returned}
 */
public record Payment(String id, String reference, long amount, String status, String failureCode, Instant createdAt,
                      Instant settledAt) {
}
