package com.engineeringwithspringboot.digitalwallet.wallet.ledger;

import com.engineeringwithspringboot.digitalwallet.wallet.account.Accounts;
import java.util.ArrayList;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Episode 10, the source's fix: split a hot account's balance over N sub-accounts. A leg that needs no balance check
 * (a credit) goes to the next sub-account in turn, so N transfers lock N different rows. A debit that must not
 * overdraw it has to see the whole balance: it locks every row and takes what it needs from them.
 */
public class SubAccounts implements HotAccountPolicy {

    private final Accounts accounts;
    private final Map<String, AtomicInteger> next = new ConcurrentHashMap<>();

    public SubAccounts(Accounts accounts) {
        this.accounts = accounts;
    }

    @Override
    public Target target(JdbcClient db, Leg leg, Accounts.Meta account, boolean check) {
        var subAccounts = accounts.subAccounts(db, account.id());
        if (check) {
            var rows = new ArrayList<String>();
            rows.add(account.id());
            rows.addAll(subAccounts);
            return new Target.Draw(leg, rows);
        }
        var turn = next.computeIfAbsent(account.id(), id -> new AtomicInteger()).getAndIncrement();
        return new Target.OneRow(leg, subAccounts.get(Math.floorMod(turn, subAccounts.size())), false);
    }
}
