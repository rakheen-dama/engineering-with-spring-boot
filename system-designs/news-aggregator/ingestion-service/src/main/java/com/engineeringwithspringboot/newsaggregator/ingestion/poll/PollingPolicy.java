package com.engineeringwithspringboot.newsaggregator.ingestion.poll;

import com.engineeringwithspringboot.newsaggregator.ingestion.publishers.Publisher;
import com.engineeringwithspringboot.newsaggregator.ingestion.rss.Feed;
import java.time.Duration;
import java.time.Instant;

/**
 * Episode 4: how often a publisher is polled, and whether the poll is conditional. Articles must reach the feed
 * within 30 minutes of publication; every request is load on the publisher's servers.
 */
interface PollingPolicy {

    /** Whether to send the last response's validators (and so get a bodiless 304 when nothing changed). */
    boolean conditional();

    /** The publisher's tier after a poll that returned {@code feed} (null after a 304) and ingested what it held. */
    String tier(Publisher publisher, Feed feed, Instant now);

    /** How long until the next poll of a publisher in {@code tier}. */
    Duration interval(String tier);
}
