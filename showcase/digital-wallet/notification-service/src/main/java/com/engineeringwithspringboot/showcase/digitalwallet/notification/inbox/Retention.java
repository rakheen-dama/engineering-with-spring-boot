package com.engineeringwithspringboot.showcase.digitalwallet.notification.inbox;

import com.engineeringwithspringboot.showcase.digitalwallet.notification.NotificationProperties;
import com.engineeringwithspringboot.showcase.digitalwallet.notification.support.PollLog;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Deletes notifications that were stored longer ago than {@code notification.retention}. Any number of instances may run it. */
@Component
class Retention {

    private static final Logger log = LoggerFactory.getLogger(Retention.class);
    private static final int BATCH = 1000;              // small enough for the statement timeout

    private final JdbcClient db;
    private final double keepSeconds;
    private final PollLog polls = new PollLog(log, "retention");

    Retention(JdbcClient db, NotificationProperties properties) {
        this.db = db;
        this.keepSeconds = properties.retention().toMillis() / 1000.0;
    }

    @Scheduled(initialDelayString = "${notification.retention-every}", fixedDelayString = "${notification.retention-every}")
    void deleteOld() {
        polls.poll(() -> {
            int total = 0;
            int deleted;
            do {
                deleted = db.sql("""
                        DELETE FROM notifications WHERE movement_id IN (
                            SELECT movement_id FROM notifications WHERE stored_at < now() - make_interval(secs => :keep)
                            LIMIT :batch FOR UPDATE SKIP LOCKED)""")
                        .param("keep", keepSeconds).param("batch", BATCH).update();
                total += deleted;
            } while (deleted == BATCH);
            if (total > 0) {
                log.info("retention: {} notifications deleted", total);
            }
        });
    }
}
