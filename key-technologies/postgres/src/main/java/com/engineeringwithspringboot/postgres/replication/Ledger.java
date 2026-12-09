package com.engineeringwithspringboot.postgres.replication;

/**
 * Episode 9b: record a payment. Returning an id is the acknowledgement: the client is told it is stored. Then
 * the primary dies and the standby is promoted. Every acknowledged payment must still be there.
 */
public interface Ledger {

    long record(long amountCents);
}
