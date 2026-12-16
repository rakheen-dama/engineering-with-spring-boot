package com.engineeringwithspringboot.digitalwallet.wallet.ledger;

import com.engineeringwithspringboot.digitalwallet.wallet.shard.Shards;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Episode 10's async-balance option, second half: takes every pending posting off the queue and adds them to their
 * accounts' cached balances, one UPDATE per account per batch, in one statement. {@code DELETE ... RETURNING} claims
 * exactly the rows it adds (a posting committed meanwhile waits for the next batch), so nothing is added twice or
 * skipped. With the other options the queue is empty and this does nothing.
 */
@Component
class BalanceApplier {

    private final Shards shards;

    BalanceApplier(Shards shards) {
        this.shards = shards;
    }

    @Scheduled(fixedDelayString = "${wallet.apply-interval}")
    void apply() {
        for (var shard : shards.all()) {
            shard.db().sql("""
                    WITH applied AS (DELETE FROM pending_postings RETURNING account_id, delta)
                    UPDATE accounts a SET balance = a.balance + s.total, version = a.version + 1
                    FROM (SELECT account_id, sum(delta) AS total FROM applied GROUP BY account_id) s
                    WHERE a.id = s.account_id""").update();
        }
    }
}
