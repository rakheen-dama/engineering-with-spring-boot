package com.engineeringwithspringboot.postgres.isolation;

import java.sql.Connection;
import org.springframework.stereotype.Component;

/**
 * Repeatable Read's snapshot, plus Serializable Snapshot Isolation: Postgres tracks read/write dependencies
 * between concurrent transactions and aborts one (SQLSTATE 40001) when they form a cycle no serial order
 * could produce. The app retries it.
 */
@Component("serializable")
class SerializableIsolation implements Isolation {

    @Override
    public int level() {
        return Connection.TRANSACTION_SERIALIZABLE;
    }
}
