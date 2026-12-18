package com.engineeringwithspringboot.showcase.digitalwallet.funding.webhook;

import com.engineeringwithspringboot.showcase.digitalwallet.funding.FundingProperties;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.requests.Requests;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.support.PollLog;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** The network's events. One only says "look now": what we book is what the network answers when we ask. */
@Component
class NetworkEvents {

    private static final Logger log = LoggerFactory.getLogger(NetworkEvents.class);
    private static final int BATCH = 1000;              // small enough for the statement timeout

    private final JdbcClient jdbc;
    private final Requests requests;
    private final Duration retention;
    private final PollLog cleaning = new PollLog(log, "removing old network events");

    NetworkEvents(JdbcClient jdbc, Requests requests, FundingProperties properties) {
        this.jdbc = jdbc;
        this.requests = requests;
        this.retention = properties.webhook().retention();
    }

    /** Stored and acted on together, or not at all: then the network sends it again. */
    @Transactional
    public void received(String id, String type, String reference) {
        boolean isNew = jdbc.sql("""
                INSERT INTO network_events (id, type, reference) VALUES (?, ?, ?) ON CONFLICT (id) DO NOTHING""")
                .params(id, type, reference).update() == 1;
        if (isNew && !requests.wake(reference)) {
            log.warn("event {} ({}) is about something that isn't ours; the comparison with the network will show it",
                    id, type);
        }
    }

    /** After {@code funding.webhook.retention}. Any number of instances may do it at once. */
    @Scheduled(cron = "0 15 3 * * *", zone = "UTC")
    void deleteOld() {
        cleaning.poll(() -> {
            int total = 0;
            int deleted;
            do {
                deleted = jdbc.sql("""
                        DELETE FROM network_events WHERE id IN (
                            SELECT id FROM network_events WHERE received_at < now() - make_interval(secs => ?)
                            ORDER BY received_at LIMIT ? FOR UPDATE SKIP LOCKED)""")
                        .params((double) retention.toSeconds(), BATCH).update();
                total += deleted;
            } while (deleted == BATCH);
            if (total > 0) {
                log.info("retention: {} network events removed", total);
            }
        });
    }
}
