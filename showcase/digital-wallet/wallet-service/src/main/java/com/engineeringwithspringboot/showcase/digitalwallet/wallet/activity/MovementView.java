package com.engineeringwithspringboot.showcase.digitalwallet.wallet.activity;

import com.engineeringwithspringboot.showcase.digitalwallet.wallet.accounts.Account;
import com.engineeringwithspringboot.showcase.digitalwallet.wallet.accounts.Person;
import com.engineeringwithspringboot.showcase.digitalwallet.wallet.ledger.Movement;
import java.time.Instant;

/**
 * A movement as one of its people sees it.
 *
 * @param effect on their balance: the amount, minus the amount, or 0 when money on hold was paid out
 * @param other  who they paid or were paid by; null unless it is a transfer
 */
public record MovementView(String id, String kind, long amount, long effect, Person other, String note, String reference,
                           Instant occurredAt) {

    public static MovementView of(Movement movement, Account me, Person other) {
        var effect = movement.fromAccount().equals(me.id()) ? -movement.amount()
                : movement.toAccount().equals(me.id()) ? movement.amount() : 0;
        return new MovementView(movement.id(), movement.kind().key(), movement.amount(), effect, other, movement.note(),
                movement.reference(), movement.createdAt());
    }
}
