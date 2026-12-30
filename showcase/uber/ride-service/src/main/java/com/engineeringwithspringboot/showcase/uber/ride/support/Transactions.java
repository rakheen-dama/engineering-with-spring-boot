package com.engineeringwithspringboot.showcase.uber.ride.support;

import java.util.function.Supplier;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * All or nothing. A request's transaction takes no longer than it has left, however many locks it waits for: Postgres ends it a
 * little before we would stop listening ({@link ConnectionPool}), so that the answer can say why.
 */
@Component
public class Transactions {

    private final TransactionTemplate transaction;
    private final JdbcClient db;

    Transactions(PlatformTransactionManager manager, JdbcClient db) {
        this.transaction = new TransactionTemplate(manager);
        this.db = db;
    }

    public <T> T run(Supplier<T> work) {
        return transaction.execute(status -> {
            if (Deadline.current() != null) {                       // a job isn't waited for: the pool's limits are enough
                long left = ConnectionPool.millisLeft();
                db.sql("""
                        SELECT set_config('lock_timeout', :one, true), set_config('statement_timeout', :one, true),
                               set_config('transaction_timeout', :all, true)""")
                        .param("one", String.valueOf(Math.max(1, left - 500))).param("all", String.valueOf(Math.max(1, left - 250)))
                        .query((row, n) -> 0).single();
            }
            return work.get();
        });
    }
}
