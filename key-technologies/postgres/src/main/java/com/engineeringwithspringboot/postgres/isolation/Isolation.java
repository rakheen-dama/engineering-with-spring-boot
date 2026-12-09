package com.engineeringwithspringboot.postgres.isolation;

/**
 * Episode 6b: a transaction isolation level, as Postgres implements it. The three anomalies in
 * {@link Anomalies} are run at each one. See <a href="https://www.postgresql.org/docs/18/transaction-iso.html">
 * Transaction Isolation</a>.
 */
public interface Isolation {

    /** A {@code java.sql.Connection.TRANSACTION_*} constant. */
    int level();
}
