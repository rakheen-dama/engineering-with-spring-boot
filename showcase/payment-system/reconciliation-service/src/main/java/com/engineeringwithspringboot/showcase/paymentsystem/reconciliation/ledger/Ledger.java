package com.engineeringwithspringboot.showcase.paymentsystem.reconciliation.ledger;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Posts journals: one per event, known by (kind, reference), so an event that is delivered again posts nothing. The
 * entries of a journal sum to zero, which Postgres checks when the transaction commits (V2__ledger.sql).
 */
@Component
public class Ledger {

    private final JdbcClient jdbc;

    Ledger(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** A charge succeeded: the network owes us the amount, and we owe it to the merchant. */
    @Transactional
    public void charged(String reference, String merchantId, long amount, String currency) {
        post("charge", reference, merchantId, currency, "network_receivable", "merchant_payable", amount);
    }

    /** The network paid for a charge: its debt to us becomes cash. */
    @Transactional
    public void settled(String reference, String merchantId, long amount, String currency) {
        post("settlement", reference, merchantId, currency, "settlement_cash", "network_receivable", amount);
    }

    private void post(String kind, String reference, String merchantId, String currency, String debit, String credit,
                      long amount) {
        // Looked up first: a conflicting insert would use up a journal number for every event delivered again.
        var journal = jdbc.sql("""
                INSERT INTO journals (kind, reference, merchant_id, currency)
                SELECT :kind, :reference, :merchant, :currency
                WHERE NOT EXISTS (SELECT 1 FROM journals WHERE kind = :kind AND reference = :reference)
                ON CONFLICT (kind, reference) DO NOTHING RETURNING id""")
                .param("kind", kind).param("reference", reference).param("merchant", merchantId)
                .param("currency", currency).query(Long.class).optional();
        if (journal.isEmpty()) {
            return;
        }
        jdbc.sql("""
                INSERT INTO entries (journal_id, account, merchant_id, reference, currency, amount)
                VALUES (:journal, :debit, :merchant, :reference, :currency, :amount),
                       (:journal, :credit, :merchant, :reference, :currency, -:amount)""")
                .param("journal", journal.get()).param("debit", debit).param("credit", credit)
                .param("merchant", merchantId).param("reference", reference).param("currency", currency)
                .param("amount", amount).update();
    }
}
