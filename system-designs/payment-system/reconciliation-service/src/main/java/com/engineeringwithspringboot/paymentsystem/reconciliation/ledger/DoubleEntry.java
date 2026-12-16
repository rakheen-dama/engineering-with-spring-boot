package com.engineeringwithspringboot.paymentsystem.reconciliation.ledger;

import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Double-entry, append-only (V2__ledger.sql). Each event posts one journal, unique by (kind, reference), so posting
 * it again adds nothing; its entries sum to zero, which the database checks at commit. A charge moves the amount into
 * {@code network_receivable} (the network owes us) and {@code merchant_payable} (we owe the merchant); its settlement
 * line moves it out of the receivable into {@code settlement_cash}. The receivable is a clearing account: per
 * transaction it must come back to zero, and a SUM finds every one that didn't.
 */
public class DoubleEntry implements Ledger {

    private final JdbcClient jdbc;
    private final TransactionTemplate transactions;

    public DoubleEntry(JdbcClient jdbc, TransactionTemplate transactions) {
        this.jdbc = jdbc;
        this.transactions = transactions;
    }

    @Override
    public void chargeSucceeded(String transactionId, String merchantId, long amount, String currency) {
        post("charge", transactionId, merchantId, currency, "network_receivable", "merchant_payable", amount);
    }

    @Override
    public void settled(String reference, String merchantId, long amount, String currency) {
        post("settlement", reference, merchantId, currency, "settlement_cash", "network_receivable", amount);
    }

    /**
     * One journal: {@code amount} debited to one account and credited to another. Nothing if already posted. In one
     * database transaction (the caller's, or its own): the balance check runs at commit, and a journal committed
     * with one leg would be refused (the settlement run, which has no transaction of its own, found that).
     */
    private void post(String kind, String reference, String merchantId, String currency, String debit, String credit,
                      long amount) {
        transactions.executeWithoutResult(status -> postIn(kind, reference, merchantId, currency, debit, credit, amount));
    }

    private void postIn(String kind, String reference, String merchantId, String currency, String debit, String credit,
                        long amount) {
        var journal = jdbc.sql("""
                INSERT INTO journals (kind, reference, merchant_id, currency) VALUES (?, ?, ?, ?)
                ON CONFLICT (kind, reference) DO NOTHING RETURNING id""")
                .params(kind, reference, merchantId, currency).query(Long.class).optional();
        if (journal.isEmpty()) {
            return;                                    // posted before: this event was delivered again
        }
        var entry = "INSERT INTO entries (journal_id, account, merchant_id, currency, reference, amount) VALUES (?, ?, ?, ?, ?, ?)";
        jdbc.sql(entry).params(journal.get(), debit, merchantId, currency, reference, amount).update();
        jdbc.sql(entry).params(journal.get(), credit, merchantId, currency, reference, -amount).update();
    }

    /** A liability is a credit balance: what we owe is minus the sum of its entries. */
    @Override
    public List<Balance> balance(String merchantId) {
        return jdbc.sql("""
                SELECT currency, -sum(amount) AS amount FROM entries
                WHERE merchant_id = ? AND account = 'merchant_payable' GROUP BY currency ORDER BY currency""")
                .param(merchantId).query(Balance.class).list();
    }

    @Override
    public List<OpenItem> clearing() {
        return jdbc.sql("""
                SELECT reference, max(merchant_id) AS merchant_id, currency, sum(amount) AS amount FROM entries
                WHERE account = 'network_receivable' GROUP BY reference, currency HAVING sum(amount) <> 0
                ORDER BY reference""")
                .query(OpenItem.class).list();
    }
}
