package com.engineeringwithspringboot.showcase.instagram.follow.support;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** One line when it goes and one when it is back, also for a store that is slow rather than gone: then some calls fail and others don't. */
class OutageLogTest {

    private final List<String> lines = new ArrayList<>();
    private final Logger logger = Seen.client(Logger.class, LoggerFactory.getLogger("unused"), (method, arguments, real) -> lines.add(method));
    private final AtomicLong nanos = new AtomicLong(Long.MAX_VALUE - 1_000_000_000L);        // it overflows in between, as it may
    private final OutageLog log = new OutageLog(logger, "the store", nanos::get);

    @Test
    void aSlowStoreIsOneOutage() {
        log.answered();
        assertThat(lines).isEmpty();
        for (int i = 0; i < 200; i++) {
            log.failed(new IOException("too slow"));
            later(Duration.ofSeconds(1));
            log.answered();
        }
        assertThat(lines).containsExactly("warn");
        later(Duration.ofSeconds(10));
        log.answered();
        log.answered();
        assertThat(lines).containsExactly("warn", "info");
        log.failed(new IOException("gone"));
        assertThat(lines).containsExactly("warn", "info", "warn");
    }

    private void later(Duration by) {
        nanos.addAndGet(by.toNanos());
    }
}
