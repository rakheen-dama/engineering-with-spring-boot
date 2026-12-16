package com.engineeringwithspringboot.paymentsystem.reconciliation.ledger;

import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * ❌ One running balance per merchant: {@code available = available + amount} when a charge succeeds. Simple, and
 * wrong twice over. The change stream delivers at least once, so a change delivered again (a consumer that crashed
 * before committing its offset, a replay after a bug fix) adds the amount again. And the money's other side isn't
 * recorded anywhere: nothing can say whether the network ever paid for a charge, so stuck money is invisible.
 */
public class BalanceTable implements Ledger {

    private final JdbcClient jdbc;

    public BalanceTable(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void chargeSucceeded(String transactionId, String merchantId, long amount, String currency) {
        jdbc.sql("""
                INSERT INTO merchant_balances (merchant_id, currency, available) VALUES (?, ?, ?)
                ON CONFLICT (merchant_id, currency) DO UPDATE SET available = merchant_balances.available + excluded.available""")
                .params(merchantId, currency, amount).update();
    }

    @Override
    public void settled(String reference, String merchantId, long amount, String currency) {
        // nowhere to put it: the balance only knows what we owe
    }

    @Override
    public List<Balance> balance(String merchantId) {
        return jdbc.sql("SELECT currency, available AS amount FROM merchant_balances WHERE merchant_id = ? ORDER BY currency")
                .param(merchantId).query(Balance.class).list();
    }

    @Override
    public List<OpenItem> clearing() {
        return List.of();
    }
}
