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
import com.engineeringwithspringboot.digitalwallet.wallet.shard.Shards;
import com.engineeringwithspringboot.digitalwallet.wallet.transfer.Idempotency;
import com.engineeringwithspringboot.digitalwallet.wallet.transfer.TransferRequest;
import com.engineeringwithspringboot.digitalwallet.wallet.transfer.TransferResult;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

/**
 * Episode 12's second ❌ option: two-phase commit with Postgres's own {@code PREPARE TRANSACTION}. Both shards do
 * their side in an open transaction and prepare it (each promises it can commit, keeping its locks); the coordinator
 * (this service) logs its decision, then commits both. Money is never lost: whatever happens, both sides commit or
 * neither does. But a prepared transaction keeps its row locks until someone commits or rolls it back: if the
 * coordinator dies after the prepares, the payer's account stays locked until it comes back
 * ({@link TwoPhaseRecovery}), and every other transfer from that account fails on its lock timeout meanwhile. The
 * Postgres docs warn about exactly this (PREPARE TRANSACTION, "Notes").
 */
public class TwoPhaseCommit implements CrossShardTransfer {

    private final Shards shards;
    private final Idempotency idempotency;
    private final Postings postings;
    private final Transactions transactions;
    private final Notifier notifier;
    private final Hooks hooks;

    public TwoPhaseCommit(Shards shards, Idempotency idempotency, Postings postings, Transactions transactions,
                          Notifier notifier, Hooks hooks) {
        this.shards = shards;
        this.idempotency = idempotency;
        this.postings = postings;
        this.transactions = transactions;
        this.notifier = notifier;
        this.hooks = hooks;
    }

    @Override
    public TransferResult transfer(Shard from, Shard to, TransferRequest r) {
        var id = UUID.randomUUID();
        try (var a = from.dataSource().getConnection(); var b = to.dataSource().getConnection()) {
            a.setAutoCommit(false);
            b.setAutoCommit(false);
            var dbA = JdbcClient.create(new SingleConnectionDataSource(a, true));
            var dbB = JdbcClient.create(new SingleConnectionDataSource(b, true));
            try {
                var earlier = idempotency.before(dbA, r, id, "COMPLETED");
                if (earlier.isPresent()) {
                    a.rollback();
                    b.rollback();
                    return earlier.get();
                }
                idempotency.record(dbA, r, id, "COMPLETED");
                postings.post(dbA, id, List.of(Leg.debit(r.from(), r.amount()), Leg.credit(dueTo(to.index()), r.amount())));
                transactions.insert(dbB, new Transactions.Row(id, "TRANSFER_IN", dueFrom(from.index()), r.to(),
                        r.amount(), "COMPLETED", null, null, null), false);
                postings.post(dbB, id, List.of(Leg.debit(dueFrom(from.index()), r.amount()), Leg.credit(r.to(), r.amount())));
                notifier.completed(dbB, Notice.of(id, "TRANSFER", r.from(), r.to(), r.amount()));
            } catch (RuntimeException e) {
                a.rollback();
                b.rollback();
                throw e;
            }
            // Phase 1: both shards promise. Phase 2 starts once the decision is logged.
            execute(a, "PREPARE TRANSACTION '" + gid(id, from) + "'");
            execute(b, "PREPARE TRANSACTION '" + gid(id, to) + "'");
            shards.get(0).db().sql("INSERT INTO two_phase_log (gid, decision) VALUES (:id, 'COMMIT')")
                    .param("id", id.toString()).update();
            hooks.at(Point.CROSS_SHARD_MIDWAY, id);
            a.setAutoCommit(true);
            b.setAutoCommit(true);
            execute(a, "COMMIT PREPARED '" + gid(id, from) + "'");
            execute(b, "COMMIT PREPARED '" + gid(id, to) + "'");
            shards.get(0).db().sql("DELETE FROM two_phase_log WHERE gid = :id").param("id", id.toString()).update();
        } catch (SQLException e) {
            throw new IllegalStateException("two-phase commit of " + id + " failed", e);
        }
        return new TransferResult(id, r.from(), r.to(), r.amount(), "COMPLETED", false);
    }

    /** The prepared transaction's name: {@code wallet:<transaction id>:<shard>}. */
    static String gid(UUID id, Shard shard) {
        return "wallet:" + id + ":" + shard.index();
    }

    private static void execute(Connection connection, String sql) throws SQLException {
        try (var statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }
}
