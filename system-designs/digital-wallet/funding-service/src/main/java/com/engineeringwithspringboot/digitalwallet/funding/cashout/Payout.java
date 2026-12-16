package com.engineeringwithspringboot.digitalwallet.funding.cashout;

import java.util.UUID;

/** A cash-out: what was asked, how far it got (FundingService's V1 migration lists the statuses). */
public record Payout(UUID id, String accountId, long amount, String bankAccount, String idempotencyKey,
                     String requestHash, String status, String networkPayoutId) {
}
