package com.engineeringwithspringboot.newsaggregator.ingestion.poll;

import com.engineeringwithspringboot.newsaggregator.ingestion.IngestionProperties;
import com.engineeringwithspringboot.newsaggregator.ingestion.publishers.Publisher;
import com.engineeringwithspringboot.newsaggregator.ingestion.rss.Feed;
import java.time.Duration;
import java.time.Instant;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * ❌ Episode 4. Every publisher every few minutes, the whole feed each time. Fresh; but most polls find
 * nothing new, a weekly magazine is fetched as often as a wire service, and every poll downloads the full feed.
 * Publishers see the load, and some block crawlers that cost them this much.
 */
@Component
@ConditionalOnProperty(name = "ingestion.polling.option", havingValue = "fixed-fast")
class FixedFastPolling implements PollingPolicy {

    private final Duration every;

    FixedFastPolling(IngestionProperties properties) {
        this.every = properties.polling().fast();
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
