package com.engineeringwithspringboot.cdc.reservations;

import java.time.Duration;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * ✅ The application knows the work exists when it makes the reservation, so it writes the work down: an
 * {@code expiry_jobs} row with {@code run_at}, in the same transaction. Any instance's runner claims due jobs
 * with {@code FOR UPDATE SKIP LOCKED}; a restart loses nothing, because nothing was only in memory.
 * (For longer, multi-step work, a durable workflow engine plays this role: see key-technologies/temporal.)
 */
@Component("durable-job")
class DurableJob implements ReservationExpiry {

    private final Inventory inventory;
    private final JdbcClient jdbc;
    private final TransactionTemplate tx;

    DurableJob(Inventory inventory, JdbcClient jdbc, TransactionTemplate tx) {
        this.inventory = inventory;
        this.jdbc = jdbc;
        this.tx = tx;
    }

    @Override
    public long reserve(String sku, int qty, Duration hold) {
        return tx.execute(status -> {
            long id = inventory.reserve("durable-job", sku, qty, hold);
            jdbc.sql("INSERT INTO expiry_jobs (reservation_id, run_at) SELECT id, expires_at FROM reservations WHERE id = :id")
                    .param("id", id).update();
            return id;
        });
    }

    @Override
    public void tick() {
        tx.executeWithoutResult(status -> {
            var due = jdbc.sql("""
                            SELECT reservation_id FROM expiry_jobs
                            WHERE done_at IS NULL AND run_at <= now()
                            ORDER BY run_at LIMIT 100 FOR UPDATE SKIP LOCKED
                            """)
                    .query(Long.class).list();
            for (long id : due) {
                inventory.release(id);
                jdbc.sql("UPDATE expiry_jobs SET done_at = now() WHERE reservation_id = :id").param("id", id).update();
            }
        });
    }

    @Override
    public void restart() {
        // Nothing to lose: the jobs are rows.
    }
}
