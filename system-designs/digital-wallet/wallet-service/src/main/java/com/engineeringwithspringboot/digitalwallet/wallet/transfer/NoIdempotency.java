package com.engineeringwithspringboot.digitalwallet.wallet.transfer;

import com.engineeringwithspringboot.digitalwallet.wallet.ledger.Transactions;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Episode 5's first ❌ option: the key is ignored. A client that retries after a lost reply sends the money twice. */
public class NoIdempotency implements Idempotency {

    private final Transactions transactions;

    public NoIdempotency(Transactions transactions) {
        this.transactions = transactions;
    }

    @Override
    public Optional<TransferResult> before(JdbcClient db, TransferRequest request, UUID id, String status) {
        return Optional.empty();
    }

    @Override
    public void record(JdbcClient db, TransferRequest request, UUID id, String status) {
        transactions.insert(db, new Transactions.Row(id, "TRANSFER", request.from(), request.to(), request.amount(),
                status, null, null, null), false);
    }
}
