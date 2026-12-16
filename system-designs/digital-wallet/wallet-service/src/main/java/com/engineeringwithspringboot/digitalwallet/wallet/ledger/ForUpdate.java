package com.engineeringwithspringboot.digitalwallet.wallet.ledger;

import com.engineeringwithspringboot.digitalwallet.wallet.WalletProperties.LockOrder;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Lock every row the posting will change with {@code SELECT ... FOR UPDATE}, then check and write relative to the
 * locked value. A second transfer on the same account waits for the first to commit and then reads the new balance
 * (at read committed; at repeatable read it is rolled back instead, episode 4b).
 * <p>
 * Episode 4: in which order. {@code request} locks the payer first: A→B and B→A, at the same time, each hold one row
 * and wait for the other, and Postgres aborts one of them as a deadlock after {@code deadlock_timeout} (1 s).
 * {@code sorted} locks in id order, so every transfer queues for the same row first.
 */
public class ForUpdate implements Locking {

    private final LockOrder order;

    public ForUpdate(LockOrder order) {
        this.order = order;
    }

    @Override
    public Map<String, Long> read(JdbcClient db, List<String> rows, Runnable afterFirst) {
        var ordered = order == LockOrder.SORTED ? rows.stream().sorted().toList() : rows;
        var balances = new LinkedHashMap<String, Long>();
        for (var row : ordered) {
            balances.put(row, db.sql("SELECT balance FROM accounts WHERE id = :id FOR UPDATE")
                    .param("id", row).query(Long.class).single());
            if (balances.size() == 1) {
                afterFirst.run();
            }
        }
        return balances;
    }

    @Override
    public void add(JdbcClient db, String row, long read, long delta) {
        db.sql("UPDATE accounts SET balance = balance + :delta, version = version + 1 WHERE id = :id")
                .param("delta", delta).param("id", row).update();
    }
}
