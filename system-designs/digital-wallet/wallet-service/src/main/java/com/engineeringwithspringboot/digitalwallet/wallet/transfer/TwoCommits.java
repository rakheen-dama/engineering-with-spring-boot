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
 * Episode 2's ❌ option: take the money from the payer (one transaction, committed), then give it to the payee
 * (another). Each step is atomic; the transfer isn't. A crash between the two commits leaves the payer debited, the
 * payee not credited, and a transaction whose entries no longer sum to zero: the money is gone.
 */
public class TwoCommits implements Posting {

    private final Idempotency idempotency;
    private final Postings postings;
    private final Notifier notifier;
    private final Hooks hooks;
    private final Isolation isolation;

    public TwoCommits(Idempotency idempotency, Postings postings, Notifier notifier, Hooks hooks, Isolation isolation) {
        this.idempotency = idempotency;
        this.postings = postings;
        this.notifier = notifier;
        this.hooks = hooks;
        this.isolation = isolation;
    }

    @Override
    public TransferResult transfer(Shard shard, TransferRequest r) {
        var id = UUID.randomUUID();
        var earlier = shard.inTransaction(isolation, () -> {
            var found = idempotency.before(shard.db(), r, id, "COMPLETED");
            if (found.isEmpty()) {
                idempotency.record(shard.db(), r, id, "COMPLETED");
                postings.post(shard.db(), id, List.of(Leg.debit(r.from(), r.amount())));
            }
            return found;
        });
        if (earlier.isPresent()) {
            return earlier.get();
        }
        hooks.at(Point.BETWEEN_COMMITS, id);
        shard.inTransaction(isolation, () -> {
            postings.post(shard.db(), id, List.of(Leg.credit(r.to(), r.amount())));
            notifier.completed(shard.db(), Notice.of(id, "TRANSFER", r.from(), r.to(), r.amount()));
            return null;
        });
        return new TransferResult(id, r.from(), r.to(), r.amount(), "COMPLETED", false);
    }
}
