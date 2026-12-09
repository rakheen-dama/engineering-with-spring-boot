package com.engineeringwithspringboot.postgres.isolation;

import java.sql.Connection;
import org.springframework.stereotype.Component;

/**
 * ❌ Postgres's default. Each statement sees a new snapshot: whatever had committed when it started. So two
 * reads in one transaction can disagree (non-repeatable read, phantom). Postgres accepts READ UNCOMMITTED
 * too, and runs it as this: it never shows uncommitted rows.
 */
@Component("read-committed")
class ReadCommitted implements Isolation {

    @Override
    public int level() {
        return Connection.TRANSACTION_READ_COMMITTED;
    }
}
