package com.engineeringwithspringboot.showcase.instagram.post.support;

import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/** The sweep, the tables and the caches' connections: one bad moment, an Error even, doesn't end a job for good. */
class JobsTest {

    @Test
    void aJobThatFailsRunsAgain() {
        var scheduler = new Jobs().taskScheduler();
        scheduler.initialize();
        try {
            var runs = new AtomicInteger();
            scheduler.scheduleWithFixedDelay(() -> {
                if (runs.incrementAndGet() == 1) {
                    throw new OutOfMemoryError("for this test");
                }
            }, Duration.ofMillis(10));
            await().atMost(Duration.ofSeconds(5)).until(() -> runs.get() > 2);
        } finally {
            scheduler.shutdown();
        }
    }
}
