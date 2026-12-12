package com.engineeringwithspringboot.cassandra;

import java.time.Instant;
import java.time.InstantSource;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/** The app's clock in tests: the system clock until {@link #freeze}, so a test can put many writes in one millisecond. */
public class TestClock implements InstantSource {

    private volatile Instant frozen;

    public void freeze(Instant at) {
        frozen = at;
    }

    public void release() {
        frozen = null;
    }

    @Override
    public Instant instant() {
        var at = frozen;
        return at != null ? at : Instant.now();
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class Config {
        @Bean
        @Primary
        TestClock testClock() {
            return new TestClock();
        }
    }
}
