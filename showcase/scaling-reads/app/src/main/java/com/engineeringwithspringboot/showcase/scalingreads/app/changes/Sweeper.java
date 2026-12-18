package com.engineeringwithspringboot.showcase.scalingreads.app.changes;

import com.engineeringwithspringboot.showcase.scalingreads.app.pages.Copies;
import com.engineeringwithspringboot.showcase.scalingreads.app.pages.RedisGate;
import com.engineeringwithspringboot.showcase.scalingreads.app.support.DatabaseErrors;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Every second, in every instance: finishes changes whose copies weren't marked. While Redis counts as away it asks
 * whether it is back, and lets pages be read from it again only after <em>every</em> open note has been applied. Two
 * instances doing the same note do no harm, only the same work twice.
 */
@Component
class Sweeper {

    private static final Logger log = LoggerFactory.getLogger(Sweeper.class);

    /** Younger notes belong to changes that are just being answered. */
    static final Duration SETTLED = Duration.ofSeconds(1);

    private final Refreshes refreshes;
    private final RedisGate gate;
    private final Copies copies;
    private final AtomicBoolean databaseAway = new AtomicBoolean();

    Sweeper(Refreshes refreshes, RedisGate gate, Copies copies) {
        this.refreshes = refreshes;
        this.gate = gate;
        this.copies = copies;
    }

    @Scheduled(fixedDelay = 1_000)
    void sweep() {
        try {
            if (gate.isOpen()) {
                report(refreshes.applyOlderThan(SETTLED));
            } else {
                reopen();
            }
            if (databaseAway.compareAndSet(true, false)) {
                log.info("the database is back");
            }
        } catch (RedisGate.Away e) {
            // the gate is closed, and it has said so in the log
        } catch (RuntimeException e) {
            if (!DatabaseErrors.unavailable(e) && !DatabaseErrors.tooSlow(e)) {
                throw e;
            }
            if (databaseAway.compareAndSet(false, true)) {
                log.warn("can't look for open notes, the database is unavailable; trying on quietly ({})",
                        e.getClass().getSimpleName());
            }
        }
    }

    private void reopen() {
        copies.newConnection();             // whatever went wrong, it was on the old one
        var losses = gate.losses();
        if (copies.answers() && gate.takeMarks(losses)) {
            // A change committed after this is marked by whoever made it. If that fails, the instance that made it
            // loses Redis itself, and its answer says that it may take a few seconds.
            report(refreshes.applyOlderThan(Duration.ZERO));
            gate.open(losses);
        }
    }

    private static void report(int applied) {
        if (applied > 0) {
            log.info("finished {} changes whose cached pages weren't marked", applied);
        }
    }
}
