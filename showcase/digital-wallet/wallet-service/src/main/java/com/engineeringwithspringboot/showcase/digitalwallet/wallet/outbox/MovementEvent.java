package com.engineeringwithspringboot.showcase.digitalwallet.wallet.outbox;

import java.time.Instant;

/**
 * Money moved (contracts/events/wallet-movement.schema.json).
 *
 * @param userId who to tell: who was paid, or who topped up or cashed out
 * @param payer  who paid them; null unless it is a transfer
 */
public record MovementEvent(String movementId, String kind, String userId, long amount, Party payer, String note,
                     String reference, Instant occurredAt) {

    public record Party(String handle, String name) {
    }
}
