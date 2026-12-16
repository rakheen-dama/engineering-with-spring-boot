package com.engineeringwithspringboot.digitalwallet.wallet.transfer;

import com.engineeringwithspringboot.digitalwallet.wallet.ledger.Transactions;
import com.engineeringwithspringboot.digitalwallet.wallet.web.ApiException;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Episode 5's fix: claim the key before doing anything, with {@code INSERT ... ON CONFLICT (idempotency_key) DO
 * NOTHING}. If another request with the key is still running, Postgres makes this one wait on the unique index until
 * that one commits (then nothing is inserted, and the next statement, at read committed, sees its row: answer with
 * it) or rolls back (then this insert goes through and the transfer runs). The row is the transfer's own, so a
 * transfer that fails (insufficient funds) rolls back its claim too, and a retry runs it again. A different request
 * reusing the key is refused (422), as Stripe does.
 */
public class UniqueKey implements Idempotency {

    private final Transactions transactions;

    public UniqueKey(Transactions transactions) {
        this.transactions = transactions;
    }

    @Override
    public Optional<TransferResult> before(JdbcClient db, TransferRequest request, UUID id, String status) {
        var claimed = transactions.insert(db, new Transactions.Row(id, "TRANSFER", request.from(), request.to(),
                request.amount(), status, request.idempotencyKey(), request.hash(), null), true);
        if (claimed == 1) {
            return Optional.empty();
        }
        var earlier = transactions.byKey(db, request.idempotencyKey()).orElseThrow();
        if (!request.hash().equals(earlier.requestHash())) {
            throw ApiException.unprocessable("idempotency_key_reused",
                    "key " + request.idempotencyKey() + " was used for a different request");
        }
        return Optional.of(TransferResult.of(earlier, true));
    }

    @Override
    public void record(JdbcClient db, TransferRequest request, UUID id, String status) {
        // before() inserted the row
    }
}
