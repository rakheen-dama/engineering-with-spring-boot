package com.engineeringwithspringboot.showcase.digitalwallet.wallet.retention;

import com.engineeringwithspringboot.showcase.digitalwallet.wallet.WalletProperties;
import com.engineeringwithspringboot.showcase.digitalwallet.wallet.support.PollLog;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Deletes what has served its purpose: events Kafka has had for a while, and old results of the ledger check. Movements
 * and entries stay for good; the service couldn't delete them if it tried. Any number of instances may run it.
 */
@Component
class Retention {

    private static final Logger log = LoggerFactory.getLogger(Retention.class);
    private static final int BATCH = 1_000;              // small enough for the statement timeout

    private final JdbcClient db;
    private final WalletProperties properties;
    private final PollLog database = new PollLog(log, "retention");

    Retention(JdbcClient db, WalletProperties properties) {
        this.db = db;
        this.properties = properties;
    }

    @Scheduled(cron = "0 20 * * * *", zone = "UTC")
    void run() {
        database.poll(() -> {
            var events = inBatches("""
                    DELETE FROM outbox WHERE id IN (
                        SELECT id FROM outbox WHERE sent_at < now() - make_interval(secs => :keep)
                        LIMIT :batch FOR UPDATE SKIP LOCKED)""", properties.relay().retention());
            var checks = inBatches("""
                    DELETE FROM ledger_checks WHERE id IN (
                        SELECT id FROM ledger_checks WHERE finished_at < now() - make_interval(secs => :keep)
                          AND id <> (SELECT max(id) FROM ledger_checks) LIMIT :batch)""",
                    properties.ledgerCheck().retention());
            if (events + checks > 0) {
                log.info("retention: {} sent events and {} ledger checks deleted", events, checks);
            }
        });
    }

    private int inBatches(String sql, Duration keep) {
        int total = 0;
        int deleted;
        do {
            deleted = db.sql(sql).param("keep", (double) keep.toSeconds()).param("batch", BATCH).update();
            total += deleted;
        } while (deleted == BATCH);
        return total;
    }
}
