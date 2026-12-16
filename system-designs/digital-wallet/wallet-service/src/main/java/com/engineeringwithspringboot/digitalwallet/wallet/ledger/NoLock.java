package com.engineeringwithspringboot.digitalwallet.wallet.ledger;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Episode 3's ❌ option: read the balances, decide, write the new balances. Every step is correct on its own, but
 * nothing stops two transfers reading the same balance: both pass the check, and the second write overwrites the
 * first (a lost update). The ledger entries are all there; the cached balance no longer adds them up.
 */
public class NoLock implements Locking {

    @Override
    public Map<String, Long> read(JdbcClient db, List<String> rows, Runnable afterFirst) {
        var balances = new LinkedHashMap<String, Long>();
        for (var row : rows) {
            balances.put(row, db.sql("SELECT balance FROM accounts WHERE id = :id").param("id", row).query(Long.class).single());
            if (balances.size() == 1) {
                afterFirst.run();
            }
        }
        return balances;
    }

    @Override
    public void add(JdbcClient db, String row, long read, long delta) {
        db.sql("UPDATE accounts SET balance = :balance, version = version + 1 WHERE id = :id")
                .param("balance", read + delta).param("id", row).update();
    }
}
