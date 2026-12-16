package com.engineeringwithspringboot.digitalwallet.wallet.transfer;

import com.engineeringwithspringboot.digitalwallet.wallet.ledger.Transactions;
import java.util.UUID;

/**
 * @param status   COMPLETED; PENDING for a cross-shard transfer on its way (episode 12); REVERSED if it came back
 * @param replayed this is the answer to an earlier request with the same idempotency key, nothing new was done
 */
public record TransferResult(UUID transactionId, String from, String to, long amount, String status, boolean replayed) {

    public static TransferResult of(Transactions.Row row, boolean replayed) {
        return new TransferResult(row.id(), row.fromAccount(), row.toAccount(), row.amount(), row.status(), replayed);
    }
}
