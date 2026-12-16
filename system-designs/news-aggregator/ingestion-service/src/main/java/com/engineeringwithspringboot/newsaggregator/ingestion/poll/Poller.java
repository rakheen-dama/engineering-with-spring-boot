package com.engineeringwithspringboot.newsaggregator.ingestion.poll;

import com.engineeringwithspringboot.newsaggregator.ingestion.IngestionProperties;
import com.engineeringwithspringboot.newsaggregator.ingestion.article.Ingest;
import com.engineeringwithspringboot.newsaggregator.ingestion.publishers.Publisher;
import com.engineeringwithspringboot.newsaggregator.ingestion.publishers.Publishers;
import com.engineeringwithspringboot.newsaggregator.ingestion.push.WebSub;
import com.engineeringwithspringboot.newsaggregator.ingestion.rss.Feed;
import com.engineeringwithspringboot.newsaggregator.ingestion.rss.RssParser;
import com.engineeringwithspringboot.newsaggregator.ingestion.trace.TraceContexts;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * The poll loop. Each tick claims the publishers that are due (moving their next poll forward, so another instance
 * skips them) and polls them one after another: fetch, parse, ingest, subscribe to a hub if the feed has one, and
 * work out when to come back ({@link PollingPolicy}, then {@link WebSub#nextPoll}).
 */
@Component
public class Poller {

    private static final Logger log = LoggerFactory.getLogger(Poller.class);
    /** How long a claim holds a publisher while it is being polled. */
    private static final Duration CLAIM = Duration.ofMinutes(2);
    /**
     * Publishers claimed per tick, polled one after another: even if every one of them takes the full fetch timeout,
     * the last is polled well inside its claim, so no other instance polls it at the same time.
     */
    private static final int BATCH = 10;

    private final IngestionProperties properties;
    private final Publishers publishers;
    private final FeedFetcher fetcher;
    private final PollingPolicy policy;
    private final Ingest ingest;
    private final WebSub webSub;
    private final InstantSource clock;
    private final TraceContexts traces;

    Poller(IngestionProperties properties, Publishers publishers, FeedFetcher fetcher, PollingPolicy policy,
           Ingest ingest, WebSub webSub, InstantSource clock, TraceContexts traces) {
        this.properties = properties;
        this.publishers = publishers;
        this.fetcher = fetcher;
        this.policy = policy;
        this.ingest = ingest;
        this.webSub = webSub;
        this.clock = clock;
        this.traces = traces;
    }

    @Scheduled(fixedDelayString = "${ingestion.tick}")
    void scheduled() {
        if (properties.scheduler()) {
            pollDue();
        }
    }

    /** Polls every publisher that is due now. Returns how many were polled. */
    public int pollDue() {
        var now = clock.instant();
        var due = publishers.claimDue(now, now.plus(CLAIM), BATCH);
        for (var publisher : due) {
            traces.continueTrace(null, "poll " + publisher.id(), () -> poll(publisher, now));
        }
        return due.size();
    }

    private void poll(Publisher publisher, Instant now) {
        var conditional = policy.conditional();
        try {
            var fetch = fetcher.fetch(publisher.feedUrl(), conditional ? publisher.etag() : null,
                    conditional ? publisher.lastModified() : null);
            Feed feed = fetch.status() == 200 ? RssParser.parse(fetch.body()) : null;
            if (feed != null && fetch.hub() != null && fetch.self() != null) {
                feed = new Feed(feed.items(), fetch.hub(), fetch.self());    // Link headers come first (WebSub 4)
            }
            if (feed != null) {
                ingest.ingest(publisher, feed.items(), "poll");
            }
            webSub.afterPoll(publisher, feed, now);
            var tier = policy.tier(publisher, feed, now);
            var current = publishers.find(publisher.id()).orElse(publisher);
            var next = webSub.nextPoll(current, now.plus(policy.interval(tier)), now);
            publishers.polled(publisher.id(), publisher.feedUrl(), now, next, tier, conditional ? fetch.etag() : null,
                    conditional ? fetch.lastModified() : null);
        } catch (RuntimeException e) {
            // Try again at the publisher's usual interval; the validators stay, so nothing is skipped.
            log.info("poll of {} failed: {}", publisher.id(), e.toString());
            var tier = publisher.tier() == null ? policy.tier(publisher, null, now) : publisher.tier();
            publishers.polled(publisher.id(), publisher.feedUrl(), now, now.plus(policy.interval(tier)), tier,
                    publisher.etag(), publisher.lastModified());
        }
    }
}
