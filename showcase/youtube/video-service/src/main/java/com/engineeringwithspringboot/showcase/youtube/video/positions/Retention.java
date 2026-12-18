package com.engineeringwithspringboot.showcase.youtube.video.positions;

import com.engineeringwithspringboot.showcase.youtube.video.support.PollLog;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Forgets positions after a year. Fine to run in several instances at once: each takes other rows. */
@Component
class Retention {

    private static final int BATCH = 1_000;

    private final PositionTable table;
    private final PollLog log = new PollLog(LoggerFactory.getLogger(Retention.class), "forgetting old positions");

    Retention(PositionTable table) {
        this.table = table;
    }

    @Scheduled(cron = "0 20 * * * *", zone = "UTC")
    void forget() {
        log.poll(() -> {
            while (table.forgetOld(BATCH) == BATCH) {
                // more where they came from
            }
        });
    }
}
