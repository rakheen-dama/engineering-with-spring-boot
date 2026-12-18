package com.engineeringwithspringboot.showcase.contention.app.orders;

import com.engineeringwithspringboot.showcase.contention.app.FrontrowProperties;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Marks lapsed holds {@code expired} and deletes old orders that came to nothing. Nothing waits for it: a hold stops
 * counting when its deadline passes, marked or not. Every instance runs both jobs, and an advisory lock lets one at a
 * time do the work; the others skip their turn.
 */
@Component
public class Housekeeping {

    private static final Logger log = LoggerFactory.getLogger(Housekeeping.class);
    private static final long SWEEP_LOCK = 4_101;
    private static final long RETENTION_LOCK = 4_102;
    private static final int BATCH = 1_000;

    private final JdbcClient jdbc;
    private final TransactionTemplate transaction;
    private final FrontrowProperties properties;

    Housekeeping(JdbcClient jdbc, PlatformTransactionManager transactionManager, FrontrowProperties properties) {
        this.jdbc = jdbc;
        this.transaction = new TransactionTemplate(transactionManager);
        this.properties = properties;
    }

    @Scheduled(fixedDelayString = "${frontrow.sweep-interval}")
    public void sweep() {
        alone(SWEEP_LOCK, "sweep", () -> jdbc.sql("""
                UPDATE orders SET status = 'expired', finished_at = expires_at
                WHERE id IN (SELECT id FROM orders WHERE status = 'held' AND expires_at <= now()
                             LIMIT 1000 FOR UPDATE SKIP LOCKED)
                RETURNING id""").query(UUID.class).list().forEach(id -> log.info("hold expired: order {}", id)));
    }

    /**
     * In batches, each a transaction of its own. A seat nobody took again after its hold ran out still points to that
     * order; the pointer is cleared first. Rows somebody else is using are skipped and left for the next night.
     */
    @Scheduled(cron = "${frontrow.retention-cron:0 40 3 * * *}")
    public void deleteOld() {
        var total = new AtomicInteger();
        var batch = new AtomicInteger();
        do {
            batch.set(0);
            alone(RETENTION_LOCK, "retention", () -> batch.set(deleteBatch()));
            total.addAndGet(batch.get());
        } while (batch.get() == BATCH);
        log.info("retention: deleted {} released or expired orders older than {}", total.get(), properties.retention());
    }

    private int deleteBatch() {
        var old = jdbc.sql("""
                SELECT id FROM orders
                WHERE status IN ('released', 'expired') AND finished_at < now() - make_interval(secs => :keep)
                ORDER BY finished_at LIMIT :batch FOR UPDATE SKIP LOCKED""")
                .param("keep", properties.retention().toSeconds()).param("batch", BATCH).query(UUID.class).list();
        if (old.isEmpty()) {
            return 0;
        }
        jdbc.sql("""
                UPDATE seats SET order_id = NULL, reserved_until = NULL WHERE id IN (
                    SELECT id FROM seats WHERE order_id IN (:old) AND status = 'available' FOR UPDATE SKIP LOCKED)""")
                .param("old", old).update();
        return jdbc.sql("""
                DELETE FROM orders o WHERE id IN (:old)
                  AND NOT EXISTS (SELECT 1 FROM seats s WHERE s.order_id = o.id)""")
                .param("old", old).update();
    }

    private void alone(long lock, String job, Runnable work) {
        try {
            transaction.executeWithoutResult(status -> {
                if (jdbc.sql("SELECT pg_try_advisory_xact_lock(:lock)").param("lock", lock).query(Boolean.class).single()) {
                    work.run();
                }
            });
        } catch (DataAccessException | TransactionException e) {
            log.warn("{} skipped, the database didn't answer: {}", job, e.getMostSpecificCause().getMessage());
        }
    }
}
