package com.engineeringwithspringboot.flink.fraud;

/** A transaction enriched with its account's owner. */
public record Payment(String txId, String accountId, String owner, String cardId, double amount, long eventTime) {

    static Payment of(Transaction tx, String owner) {
        return new Payment(tx.txId(), tx.accountId(), owner, tx.cardId(), tx.amount(), tx.eventTime());
    }
}
