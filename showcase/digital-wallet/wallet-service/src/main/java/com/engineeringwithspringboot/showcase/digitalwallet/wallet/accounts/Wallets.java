package com.engineeringwithspringboot.showcase.digitalwallet.wallet.accounts;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** What accounts hold, to be shown. Whoever moves money reads it under a lock instead ({@code ledger.Balances}). */
@Component
public class Wallets {

    /**
     * @param balance can be spent now
     * @param onHold  held for cash-outs that haven't ended; not part of the balance
     */
    public record Holding(long balance, long onHold) {
    }

    /** What the ledger has booked with the outside world; a cash-out that came back isn't paid out. */
    public record Totals(long toppedUp, long onHold, long paidOut) {
    }

    private final JdbcClient db;

    Wallets(JdbcClient db) {
        this.db = db;
    }

    /** One statement, so both are of the same moment: money on its way from one to the other is in exactly one of them. */
    public Holding of(Account account) {
        return db.sql("""
                SELECT (SELECT sum(amount) FROM balances WHERE account_id = :id)::bigint AS balance,
                       (SELECT coalesce(sum(CASE kind WHEN 'cash_out_hold' THEN amount ELSE -amount END), 0) FROM movements
                        WHERE owner_account = :id AND kind IN ('cash_out_hold', 'cash_out_paid', 'cash_out_given_back')
                       )::bigint AS on_hold""")
                .param("id", account.id()).query(Holding.class).single();
    }

    public Totals totals() {
        return db.sql("""
                SELECT (-sum(amount) FILTER (WHERE account_id = :funding))::bigint AS topped_up,
                       (sum(amount) FILTER (WHERE account_id = :onHold))::bigint AS on_hold,
                       (sum(amount) FILTER (WHERE account_id = :paidOut))::bigint AS paid_out
                FROM balances WHERE account_id IN (:funding, :onHold, :paidOut)""")
                .param("funding", Account.FUNDING.id()).param("onHold", Account.ON_HOLD.id())
                .param("paidOut", Account.PAID_OUT.id()).query(Totals.class).single();
    }
}
