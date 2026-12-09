package com.engineeringwithspringboot.postgres.isolation;

import java.sql.Connection;
import org.springframework.stereotype.Component;

/**
 * ❌ (for write skew only) One snapshot for the whole transaction, taken at its first statement. In Postgres
 * that rules out phantoms too, which the SQL standard does not require at this level. It does not stop two
 * transactions from each reading what the other is about to change, and both committing (write skew).
 */
@Component("repeatable-read")
class RepeatableRead implements Isolation {

    @Override
    public int level() {
        return Connection.TRANSACTION_REPEATABLE_READ;
    }
}
