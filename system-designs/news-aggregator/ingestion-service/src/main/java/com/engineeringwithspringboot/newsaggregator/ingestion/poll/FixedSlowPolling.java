package com.engineeringwithspringboot.newsaggregator.ingestion.poll;

import com.engineeringwithspringboot.newsaggregator.ingestion.IngestionProperties;
import com.engineeringwithspringboot.newsaggregator.ingestion.publishers.Publisher;
import com.engineeringwithspringboot.newsaggregator.ingestion.rss.Feed;
import java.time.Duration;
import java.time.Instant;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * ❌ Episode 4. Every publisher every few hours (the high-level design's 3–6 hours), the whole feed each time.
 * Cheap for publishers; but a story published just after a poll waits hours to be found.
 */
@Component
@ConditionalOnProperty(name = "ingestion.polling.option", havingValue = "fixed-slow")
class FixedSlowPolling implements PollingPolicy {

    private final Duration every;

    FixedSlowPolling(IngestionProperties properties) {
        this.every = properties.polling().slow();
    }

    @Override
    public boolean conditional() {
        return false;
    }

    @Override
    public String tier(Publisher publisher, Feed feed, Instant now) {
        return "ALL";
    }

    @Override
    public Duration interval(String tier) {
        return every;
    }
}
