package com.engineeringwithspringboot.newsaggregator.ingestion.poll;

import com.engineeringwithspringboot.newsaggregator.ingestion.IngestionProperties;
import com.engineeringwithspringboot.newsaggregator.ingestion.publishers.Publisher;
import com.engineeringwithspringboot.newsaggregator.ingestion.rss.Feed;
import java.time.Duration;
import java.time.Instant;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * ✅ Episode 4. A publisher is polled as often as it publishes: its tier comes from how many items its feed shows
 * for the last day (HIGH, MEDIUM, LOW). Every poll is conditional, so a feed that hasn't changed costs the
 * publisher a 304 with no body.
 */
@Component
@ConditionalOnProperty(name = "ingestion.polling.option", havingValue = "tiered-conditional", matchIfMissing = true)
class TieredConditionalPolling implements PollingPolicy {

    private final IngestionProperties.Polling polling;

    TieredConditionalPolling(IngestionProperties properties) {
        this.polling = properties.polling();
    }

    @Override
    public boolean conditional() {
        return true;
    }

    @Override
    public String tier(Publisher publisher, Feed feed, Instant now) {
        if (feed == null) {
            return publisher.tier() == null ? "MEDIUM" : publisher.tier();
        }
        var dayAgo = now.minus(Duration.ofDays(1));
        long lastDay = feed.items().stream().filter(i -> i.publishedAt().isAfter(dayAgo)).count();
        return lastDay >= polling.highPerDay() ? "HIGH" : lastDay >= polling.mediumPerDay() ? "MEDIUM" : "LOW";
    }

    @Override
    public Duration interval(String tier) {
        return switch (tier) {
            case "HIGH" -> polling.high();
            case "LOW" -> polling.low();
            default -> polling.medium();
        };
    }
}
