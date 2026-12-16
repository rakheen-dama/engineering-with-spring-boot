package com.engineeringwithspringboot.digitalwallet.wallet.transfer;

import com.engineeringwithspringboot.digitalwallet.wallet.ledger.Transactions;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Episode 5's second ❌ option, the source's code: look the key up first; if it is there, return that transaction;
 * if not, go ahead and insert it with the key. A retry after the first request committed is answered correctly. Two
 * requests with the same key at the same time both find nothing, both go ahead, and the second one's INSERT waits on
 * the unique index, then fails (23505): a 500 for a request that did in fact succeed. And a request with the same key
 * but a different body gets the first one's answer.
 */
public class CheckFirst implements Idempotency {

    private final Transactions transactions;

    public CheckFirst(Transactions transactions) {
        this.transactions = transactions;
    }

    @Override
    public Optional<TransferResult> before(JdbcClient db, TransferRequest request, UUID id, String status) {
        if (request.idempotencyKey() == null) {
            return Optional.empty();
        }
        return transactions.byKey(db, request.idempotencyKey()).map(row -> TransferResult.of(row, true));
    }

    @Override
    public void record(JdbcClient db, TransferRequest request, UUID id, String status) {
        transactions.insert(db, new Transactions.Row(id, "TRANSFER", request.from(), request.to(), request.amount(),
                status, request.idempotencyKey(), request.hash(), null), false);
    }
}
