package com.engineeringwithspringboot.digitalwallet.wallet.ledger;

import com.engineeringwithspringboot.digitalwallet.wallet.account.Accounts;
import com.engineeringwithspringboot.digitalwallet.wallet.ledger.WalletHooks.Point;
import com.engineeringwithspringboot.digitalwallet.wallet.web.ApiException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Writes a transaction's legs, inside the caller's database transaction: lock (or read) the rows, check that no
 * debit overdraws its account, then insert one ledger entry per row touched and move the cached balances by the same
 * amounts. A transfer's legs sum to zero, so its entries do too.
 */
@Component
public class Postings {

    private final Accounts accounts;
    private final Locking locking;
    private final HotAccountPolicy hotAccounts;
    private final Hooks hooks;

    Postings(Accounts accounts, Locking locking, HotAccountPolicy hotAccounts, Hooks hooks) {
        this.accounts = accounts;
        this.locking = locking;
        this.hotAccounts = hotAccounts;
        this.hooks = hooks;
    }

    public void post(JdbcClient db, UUID transactionId, List<Leg> legs) {
        var meta = accounts.meta(db, legs.stream().map(Leg::account).distinct().toList());
        var targets = new ArrayList<Target>();
        for (var leg : legs) {
            var account = meta.get(leg.account());
            if (!leg.isDebit() && account.frozen() && !leg.refund()) {
                throw ApiException.unprocessable("account_frozen", leg.account() + " is frozen");
            }
            var check = leg.isDebit() && !account.allowNegative();
            targets.add(account.hot() ? hotAccounts.target(db, leg, account, check) : new Target.OneRow(leg, account.id(), check));
        }

        var rows = new LinkedHashSet<String>();
        targets.forEach(t -> rows.addAll(t.rows()));
        var balances = locking.read(db, List.copyOf(rows), () -> hooks.at(Point.AFTER_FIRST_LOCK, transactionId));
        hooks.at(Point.AFTER_LOCKS, transactionId);

        for (var target : targets) {
            var available = target.rows().stream().mapToLong(balances::get).sum();
            boolean checked = target instanceof Target.Draw || (target instanceof Target.OneRow one && one.check());
            if (checked && available < -target.leg().amount()) {
                throw ApiException.unprocessable("insufficient_funds",
                        target.leg().account() + " holds " + available + ", needs " + -target.leg().amount());
            }
        }
        hooks.at(Point.AFTER_BALANCE_CHECK, transactionId);

        for (var target : targets) {
            switch (target) {
                case Target.OneRow one -> write(db, transactionId, one.row(), balances, one.leg().amount());
                case Target.Draw draw -> {
                    var remaining = -draw.leg().amount();
                    for (var row : draw.rows()) {
                        var take = Math.min(Math.max(balances.get(row), 0), remaining);
                        if (take > 0) {
                            write(db, transactionId, row, balances, -take);
                            remaining -= take;
                        }
                    }
                }
                case Target.Pending pending -> {
                    var entry = entry(db, transactionId, pending.account(), pending.leg().amount());
                    db.sql("INSERT INTO pending_postings (entry_id, account_id, delta) VALUES (:entry, :account, :delta)")
                            .param("entry", entry).param("account", pending.account())
                            .param("delta", pending.leg().amount()).update();
                }
            }
        }
    }

    private void write(JdbcClient db, UUID transactionId, String row, Map<String, Long> balances, long delta) {
        entry(db, transactionId, row, delta);
        locking.add(db, row, balances.get(row), delta);
        balances.put(row, balances.get(row) + delta);
    }

    private static long entry(JdbcClient db, UUID transactionId, String account, long delta) {
        return db.sql("""
                INSERT INTO ledger_entries (transaction_id, account_id, direction, amount)
                VALUES (:tx, :account, :direction, :amount) RETURNING id""")
                .param("tx", transactionId).param("account", account)
                .param("direction", delta > 0 ? "CREDIT" : "DEBIT").param("amount", Math.abs(delta))
                .query(Long.class).single();
    }
}
