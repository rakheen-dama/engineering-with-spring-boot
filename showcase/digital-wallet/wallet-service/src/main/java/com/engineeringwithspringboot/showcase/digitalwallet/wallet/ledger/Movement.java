package com.engineeringwithspringboot.showcase.digitalwallet.wallet.ledger;

import java.time.Instant;

/** A movement of money as it was recorded. It never changes. */
public record Movement(String id, Kind kind, String fromAccount, String toAccount, String ownerAccount, long amount,
                       String note, String reference, Instant createdAt) {
}
