package com.engineeringwithspringboot.digitalwallet.wallet.ledger;

import com.engineeringwithspringboot.digitalwallet.wallet.shard.AccountIds;
import com.engineeringwithspringboot.digitalwallet.wallet.shard.Shard;
import com.engineeringwithspringboot.digitalwallet.wallet.shard.Shards;
import java.util.ArrayList;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;

/**
 * The reconciliation the source runs nightly: does the ledger add up? Per shard, in one snapshot:
 * <ul>
 *   <li>every transaction's entries sum to zero (double entry);
 *   <li>every account's cached balance, plus its pending postings, equals the sum of its entries;
 *   <li>all balances together sum to zero.
 * </ul>
 * And, across shards, what the system accounts hold, for the comparison with the payment network's own totals.
 */
@Component
public class LedgerCheck {

    /**
     * @param fundedFromNetwork money that came in by top-ups (minus {@code sys:funding})
     * @param inTransit         cash-outs held, not yet paid out or reversed
     * @param paidOut           what the network has paid out
     * @param dueBetweenShards  episode 12: all due-to and due-from accounts together (zero once nothing is in flight)
     * @param userBalances      everything users hold (cached balances and pending postings)
     */
    public record Report(long unbalancedTransactions, List<String> driftedAccounts, long sumOfBalances, long pending,
                         long fundedFromNetwork, long inTransit, long paidOut, long dueBetweenShards, long userBalances) {
    }

    private final Shards shards;

    LedgerCheck(Shards shards) {
        this.shards = shards;
    }

    public Report run() {
        long unbalanced = 0, sum = 0, pending = 0, funding = 0, inTransit = 0, paidOut = 0, due = 0, users = 0;
        var drifted = new ArrayList<String>();
        for (var shard : shards.all()) {
            var r = shard.inTransaction(Isolation.REPEATABLE_READ, () -> check(shard));
            unbalanced += r.unbalancedTransactions();
            drifted.addAll(r.driftedAccounts());
            sum += r.sumOfBalances();
            pending += r.pending();
            funding += r.fundedFromNetwork();
            inTransit += r.inTransit();
            paidOut += r.paidOut();
            due += r.dueBetweenShards();
            users += r.userBalances();
        }
        return new Report(unbalanced, drifted, sum, pending, funding, inTransit, paidOut, due, users);
    }

    private Report check(Shard shard) {
        var db = shard.db();
        var unbalanced = db.sql("""
                SELECT count(*) FROM (SELECT transaction_id FROM ledger_entries
                                      GROUP BY transaction_id HAVING sum(signed_amount) <> 0) t""")
                .query(Long.class).single();
        var drifted = db.sql("""
                SELECT a.id FROM accounts a
                LEFT JOIN (SELECT account_id, sum(signed_amount) AS total FROM ledger_entries GROUP BY account_id) e
                       ON e.account_id = a.id
                LEFT JOIN (SELECT account_id, sum(delta) AS total FROM pending_postings GROUP BY account_id) p
                       ON p.account_id = a.id
                WHERE a.balance + coalesce(p.total, 0) <> coalesce(e.total, 0)
                ORDER BY a.id""")
                .query(String.class).list();
        var sum = db.sql("SELECT coalesce(sum(balance), 0) FROM accounts").query(Long.class).single();
        var pending = db.sql("SELECT coalesce(sum(delta), 0) FROM pending_postings").query(Long.class).single();
        var users = db.sql("""
                SELECT coalesce(sum(balance), 0) FROM accounts WHERE kind = 'USER'""").query(Long.class).single()
                + db.sql("""
                SELECT coalesce(sum(p.delta), 0) FROM pending_postings p JOIN accounts a ON a.id = p.account_id
                WHERE a.kind = 'USER'""").query(Long.class).single();
        var due = db.sql("SELECT coalesce(sum(balance), 0) FROM accounts WHERE id LIKE 'sys:due-%'")
                .query(Long.class).single();
        return new Report(unbalanced, drifted.stream().map(id -> shard.index() + ":" + id).toList(), sum, pending,
                -total(db, AccountIds.FUNDING), total(db, AccountIds.IN_TRANSIT), total(db, AccountIds.PAID_OUT),
                due, users);
    }

    /** A (possibly hot) account's balance: its rows plus its pending postings. */
    private static long total(JdbcClient db, String account) {
        return db.sql("""
                SELECT (SELECT coalesce(sum(balance), 0) FROM accounts WHERE id = :id OR parent_id = :id)
                     + (SELECT coalesce(sum(delta), 0) FROM pending_postings WHERE account_id = :id)""")
                .param("id", account).query(Long.class).single();
    }
}
