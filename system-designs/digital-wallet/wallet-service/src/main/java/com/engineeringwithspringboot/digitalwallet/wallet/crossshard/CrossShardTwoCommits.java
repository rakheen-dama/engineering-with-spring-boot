package com.engineeringwithspringboot.digitalwallet.wallet.crossshard;

import static com.engineeringwithspringboot.digitalwallet.wallet.shard.AccountIds.dueFrom;
import static com.engineeringwithspringboot.digitalwallet.wallet.shard.AccountIds.dueTo;

import com.engineeringwithspringboot.digitalwallet.wallet.ledger.Hooks;
import com.engineeringwithspringboot.digitalwallet.wallet.ledger.Leg;
import com.engineeringwithspringboot.digitalwallet.wallet.ledger.Postings;
import com.engineeringwithspringboot.digitalwallet.wallet.ledger.Transactions;
import com.engineeringwithspringboot.digitalwallet.wallet.ledger.WalletHooks.Point;
import com.engineeringwithspringboot.digitalwallet.wallet.notify.Notice;
import com.engineeringwithspringboot.digitalwallet.wallet.notify.Notifier;
import com.engineeringwithspringboot.digitalwallet.wallet.shard.Shard;
import com.engineeringwithspringboot.digitalwallet.wallet.transfer.Idempotency;
import com.engineeringwithspringboot.digitalwallet.wallet.transfer.TransferRequest;
import com.engineeringwithspringboot.digitalwallet.wallet.transfer.TransferResult;
import java.util.List;
import java.util.UUID;
import org.springframework.transaction.annotation.Isolation;

/**
 * Episode 12's first ❌ option: episode 2's mistake across databases. Commit the payer's side on its shard, then the
 * payee's on theirs. A crash in between (or a payee's shard that refuses) leaves the money in the payer shard's
 * {@code due-to} account, and nothing remembers to finish or undo it.
 */
public class CrossShardTwoCommits implements CrossShardTransfer {

    private final Idempotency idempotency;
    private final Postings postings;
    private final Transactions transactions;
    private final Notifier notifier;
    private final Hooks hooks;
    private final Isolation isolation;

    public CrossShardTwoCommits(Idempotency idempotency, Postings postings, Transactions transactions,
                                Notifier notifier, Hooks hooks, Isolation isolation) {
        this.idempotency = idempotency;
        this.postings = postings;
        this.transactions = transactions;
        this.notifier = notifier;
        this.hooks = hooks;
        this.isolation = isolation;
    }

    @Override
    public TransferResult transfer(Shard from, Shard to, TransferRequest r) {
        var id = UUID.randomUUID();
        var earlier = from.inTransaction(isolation, () -> {
            var found = idempotency.before(from.db(), r, id, "COMPLETED");
            if (found.isEmpty()) {
                idempotency.record(from.db(), r, id, "COMPLETED");
                postings.post(from.db(), id, List.of(Leg.debit(r.from(), r.amount()), Leg.credit(dueTo(to.index()), r.amount())));
            }
            return found;
        });
        if (earlier.isPresent()) {
            return earlier.get();
        }
        hooks.at(Point.CROSS_SHARD_MIDWAY, id);
        to.inTransaction(isolation, () -> {
            transactions.insert(to.db(), new Transactions.Row(id, "TRANSFER_IN", dueFrom(from.index()), r.to(),
                    r.amount(), "COMPLETED", null, null, null), false);
            postings.post(to.db(), id, List.of(Leg.debit(dueFrom(from.index()), r.amount()), Leg.credit(r.to(), r.amount())));
            notifier.completed(to.db(), Notice.of(id, "TRANSFER", r.from(), r.to(), r.amount()));
            return null;
        });
        return new TransferResult(id, r.from(), r.to(), r.amount(), "COMPLETED", false);
    }
}
