package com.engineeringwithspringboot.digitalwallet.wallet.crossshard;

import static com.engineeringwithspringboot.digitalwallet.wallet.shard.AccountIds.dueTo;

import com.engineeringwithspringboot.digitalwallet.wallet.ledger.Hooks;
import com.engineeringwithspringboot.digitalwallet.wallet.ledger.Leg;
import com.engineeringwithspringboot.digitalwallet.wallet.ledger.Postings;
import com.engineeringwithspringboot.digitalwallet.wallet.ledger.WalletHooks.Point;
import com.engineeringwithspringboot.digitalwallet.wallet.shard.Shard;
import com.engineeringwithspringboot.digitalwallet.wallet.trace.TraceContexts;
import com.engineeringwithspringboot.digitalwallet.wallet.transfer.Idempotency;
import com.engineeringwithspringboot.digitalwallet.wallet.transfer.TransferRequest;
import com.engineeringwithspringboot.digitalwallet.wallet.transfer.TransferResult;
import java.util.List;
import java.util.UUID;
import org.springframework.transaction.annotation.Isolation;

/**
 * Episode 12's fix: a saga of two local transactions. Step 1, on the payer's shard: debit the payer, credit what this
 * shard owes the payee's, and record the transfer as DEBITED, all in one transaction. Step 2, on the payee's shard,
 * delivered by {@link SagaRelay} (now, and again by its poller until done): debit what the payer's shard sent, credit
 * the payee; at most once, by the transfer's id. If the payee's shard refuses (the account is frozen), the
 * compensating step on the payer's shard gives the money back. No step holds a lock on another shard, and a crash
 * between steps only delays step 2. The payer sees the debit at once; the payee sees the credit one delivery later.
 */
public class Saga implements CrossShardTransfer {

    private final Idempotency idempotency;
    private final Postings postings;
    private final SagaRelay relay;
    private final TraceContexts traces;
    private final Hooks hooks;
    private final Isolation isolation;

    public Saga(Idempotency idempotency, Postings postings, SagaRelay relay, TraceContexts traces, Hooks hooks,
                Isolation isolation) {
        this.idempotency = idempotency;
        this.postings = postings;
        this.relay = relay;
        this.traces = traces;
        this.hooks = hooks;
        this.isolation = isolation;
    }

    @Override
    public TransferResult transfer(Shard from, Shard to, TransferRequest r) {
        var id = UUID.randomUUID();
        var earlier = from.inTransaction(isolation, () -> {
            var found = idempotency.before(from.db(), r, id, "PENDING");
            if (found.isEmpty()) {
                idempotency.record(from.db(), r, id, "PENDING");
                postings.post(from.db(), id, List.of(Leg.debit(r.from(), r.amount()), Leg.credit(dueTo(to.index()), r.amount())));
                from.db().sql("""
                        INSERT INTO shard_transfers (transfer_id, from_account, to_account, to_shard, amount, status, traceparent)
                        VALUES (:id, :from, :to, :toShard, :amount, 'DEBITED', :traceparent)""")
                        .param("id", id).param("from", r.from()).param("to", r.to()).param("toShard", to.index())
                        .param("amount", r.amount()).param("traceparent", traces.current()).update();
            }
            return found;
        });
        if (earlier.isPresent()) {
            return earlier.get();
        }
        hooks.at(Point.CROSS_SHARD_MIDWAY, id);
        var status = relay.deliver(from, id);
        return new TransferResult(id, r.from(), r.to(), r.amount(), status, false);
    }
}
