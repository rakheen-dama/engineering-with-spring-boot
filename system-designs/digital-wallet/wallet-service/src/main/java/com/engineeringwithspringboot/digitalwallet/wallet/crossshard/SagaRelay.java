package com.engineeringwithspringboot.digitalwallet.wallet.crossshard;

import static com.engineeringwithspringboot.digitalwallet.wallet.shard.AccountIds.dueFrom;
import static com.engineeringwithspringboot.digitalwallet.wallet.shard.AccountIds.dueTo;

import com.engineeringwithspringboot.digitalwallet.wallet.ledger.Leg;
import com.engineeringwithspringboot.digitalwallet.wallet.ledger.Postings;
import com.engineeringwithspringboot.digitalwallet.wallet.ledger.Transactions;
import com.engineeringwithspringboot.digitalwallet.wallet.notify.Notice;
import com.engineeringwithspringboot.digitalwallet.wallet.notify.Notifier;
import com.engineeringwithspringboot.digitalwallet.wallet.shard.Shard;
import com.engineeringwithspringboot.digitalwallet.wallet.shard.Shards;
import com.engineeringwithspringboot.digitalwallet.wallet.web.ApiException;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;

/**
 * The saga's step 2 and its compensation (episode 12). Called right after step 1, and by a poller for every transfer
 * still DEBITED (a crash after step 1, or a delivery that failed). Safe to run twice, or twice at once: the payee's
 * shard records each transfer it received under its id ({@code shard_transfers_in}), so a second delivery credits
 * nothing, and the payer's shard moves a transfer out of DEBITED once, to DELIVERED or (if the payee's shard
 * refused) to REVERSED with the money given back. A refusal is final here: an account is never unfrozen.
 */
@Component
public class SagaRelay {

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(SagaRelay.class);

    record Outgoing(UUID transferId, String fromAccount, String toAccount, int toShard, long amount, String status) {
    }

    private final Shards shards;
    private final Postings postings;
    private final Transactions transactions;
    private final Notifier notifier;

    SagaRelay(Shards shards, Postings postings, Transactions transactions, Notifier notifier) {
        this.shards = shards;
        this.postings = postings;
        this.transactions = transactions;
        this.notifier = notifier;
    }

    /** Delivers one transfer; returns the payer's view of it: COMPLETED, REVERSED (or PENDING, if still open). */
    public String deliver(Shard from, UUID transferId) {
        var out = from.db().sql("""
                SELECT transfer_id, from_account, to_account, to_shard, amount, status FROM shard_transfers
                WHERE transfer_id = :id""").param("id", transferId).query(Outgoing.class).single();
        if (!out.status().equals("DEBITED")) {
            return status(from, transferId);
        }
        var to = shards.get(out.toShard());
        boolean accepted;
        try {
            to.inTransaction(Isolation.READ_COMMITTED, () -> {
                var fresh = to.db().sql("""
                        INSERT INTO shard_transfers_in (transfer_id, from_shard) VALUES (:id, :from)
                        ON CONFLICT DO NOTHING""").param("id", transferId).param("from", from.index()).update() == 1;
                if (fresh) {
                    transactions.insert(to.db(), new Transactions.Row(transferId, "TRANSFER_IN", dueFrom(from.index()),
                            out.toAccount(), out.amount(), "COMPLETED", null, null, null), false);
                    postings.post(to.db(), transferId, List.of(Leg.debit(dueFrom(from.index()), out.amount()),
                            Leg.credit(out.toAccount(), out.amount())));
                    notifier.completed(to.db(), Notice.of(transferId, "TRANSFER", out.fromAccount(), out.toAccount(), out.amount()));
                }
                return null;
            });
            accepted = true;
        } catch (ApiException e) {
            if (e.status() != HttpStatus.UNPROCESSABLE_CONTENT && e.status() != HttpStatus.NOT_FOUND) {
                throw e;
            }
            accepted = false;          // the payee's account is frozen or gone: compensate
        }
        var delivered = accepted;
        return from.inTransaction(Isolation.READ_COMMITTED, () -> {
            var next = delivered ? "DELIVERED" : "REVERSED";
            var moved = from.db().sql("""
                    UPDATE shard_transfers SET status = :next, updated_at = now()
                    WHERE transfer_id = :id AND status = 'DEBITED'""")
                    .param("next", next).param("id", transferId).update() == 1;
            if (moved && delivered) {
                transactions.setStatus(from.db(), transferId, "COMPLETED");
            } else if (moved) {
                var reversal = UUID.randomUUID();
                transactions.insert(from.db(), new Transactions.Row(reversal, "TRANSFER_REVERSAL", dueTo(out.toShard()),
                        out.fromAccount(), out.amount(), "COMPLETED", null, null, transferId.toString()), false);
                postings.post(from.db(), reversal, List.of(Leg.debit(dueTo(out.toShard()), out.amount()),
                        Leg.refund(out.fromAccount(), out.amount())));
                transactions.setStatus(from.db(), transferId, "REVERSED");
            }
            return status(from, transferId);
        });
    }

    /** Finishes what a crash (or a failed delivery) left open: every transfer DEBITED for over half a second. */
    @Scheduled(fixedDelayString = "${wallet.relay-interval}")
    void deliverOpen() {
        if (shards.count() < 2) {
            return;
        }
        for (var shard : shards.all()) {
            List<UUID> open;
            try {
                open = shard.db().sql("""
                        SELECT transfer_id FROM shard_transfers
                        WHERE status = 'DEBITED' AND created_at < now() - interval '500 milliseconds'
                        ORDER BY created_at LIMIT 100""").query(UUID.class).list();
            } catch (RuntimeException e) {
                log.warn("shard {} unavailable for the saga's scan; the others go on", shard.index(), e);
                continue;
            }
            for (var id : open) {
                try {
                    deliver(shard, id);
                } catch (RuntimeException e) {
                    log.warn("delivery of cross-shard transfer {} failed; retried on the next run", id, e);
                }
            }
        }
    }

    private String status(Shard from, UUID transferId) {
        return transactions.byId(from.db(), transferId).orElseThrow().status();
    }
}
