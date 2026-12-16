package com.engineeringwithspringboot.digitalwallet.wallet.transfer;

import com.engineeringwithspringboot.digitalwallet.wallet.ledger.Hooks;
import com.engineeringwithspringboot.digitalwallet.wallet.ledger.Leg;
import com.engineeringwithspringboot.digitalwallet.wallet.ledger.Postings;
import com.engineeringwithspringboot.digitalwallet.wallet.ledger.WalletHooks.Point;
import com.engineeringwithspringboot.digitalwallet.wallet.notify.Notice;
import com.engineeringwithspringboot.digitalwallet.wallet.notify.Notifier;
import com.engineeringwithspringboot.digitalwallet.wallet.shard.Shard;
import java.util.List;
import java.util.UUID;
import org.springframework.transaction.annotation.Isolation;

/**
 * Episode 2's fix, and the source's transfer: idempotency check, lock, balance check, the transaction row, a debit
 * entry and a credit entry, both cached balances, the notification's outbox row, all in one local transaction. A
 * crash anywhere leaves either all of it or none of it.
 */
public class OneTransaction implements Posting {

    private final Idempotency idempotency;
    private final Postings postings;
    private final Notifier notifier;
    private final Hooks hooks;
    private final Isolation isolation;

    public OneTransaction(Idempotency idempotency, Postings postings, Notifier notifier, Hooks hooks, Isolation isolation) {
        this.idempotency = idempotency;
        this.postings = postings;
        this.notifier = notifier;
        this.hooks = hooks;
        this.isolation = isolation;
    }

    @Override
    public TransferResult transfer(Shard shard, TransferRequest r) {
        var id = UUID.randomUUID();
        return shard.inTransaction(isolation, () -> {
            var earlier = idempotency.before(shard.db(), r, id, "COMPLETED");
            if (earlier.isPresent()) {
                return earlier.get();
            }
            hooks.at(Point.AFTER_FIRST_STATEMENT, id);
            idempotency.record(shard.db(), r, id, "COMPLETED");
            postings.post(shard.db(), id, List.of(Leg.debit(r.from(), r.amount()), Leg.credit(r.to(), r.amount())));
            notifier.completed(shard.db(), Notice.of(id, "TRANSFER", r.from(), r.to(), r.amount()));
            return new TransferResult(id, r.from(), r.to(), r.amount(), "COMPLETED", false);
        });
    }
}
