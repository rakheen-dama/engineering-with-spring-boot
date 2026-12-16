package com.engineeringwithspringboot.digitalwallet.funding.topup;

import java.util.UUID;

/** A top-up: PENDING until the network's charge settles, then CREDITED (the wallet has the money) or FAILED. */
public record TopUp(UUID id, String accountId, long amount, String card, String idempotencyKey, String requestHash,
                    String status, String chargeId, int attempts) {
}
