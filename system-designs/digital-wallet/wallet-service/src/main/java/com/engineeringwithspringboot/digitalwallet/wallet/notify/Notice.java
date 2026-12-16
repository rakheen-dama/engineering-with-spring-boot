package com.engineeringwithspringboot.digitalwallet.wallet.notify;

import java.util.UUID;

/**
 * A completed movement of money, as notification-service hears of it ({@code wallet.transactions}, key = transaction
 * id; contracts/events/wallet-transaction.schema.json). It tells the user accounts among {@code from} and {@code to}.
 */
public record Notice(UUID transactionId, String kind, String from, String to, long amount) {

    public static Notice of(UUID transactionId, String kind, String from, String to, long amount) {
        return new Notice(transactionId, kind, from, to, amount);
    }
}
