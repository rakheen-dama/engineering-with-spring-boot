package com.engineeringwithspringboot.newsaggregator.systemtests.ep05;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.newsaggregator.ingestion.poll.Poller;
import com.engineeringwithspringboot.newsaggregator.systemtests.support.Newsroom.Draft;
import com.engineeringwithspringboot.newsaggregator.systemtests.support.Service;
import com.engineeringwithspringboot.newsaggregator.systemtests.support.SystemTest;
import com.engineeringwithspringboot.newsaggregator.systemtests.support.SystemUnderTest;
import com.engineeringwithspringboot.newsaggregator.systemtests.support.TestClock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/**
 * Episode 5: push. A publisher with a WebSub hub tells us about a story the moment it is published: no polling
 * delay, no wasted requests. But a push can be lost (the hub gave up on a delivery), and a subscription is a lease
 * that ends. Articles must still arrive: a lost push within the 30-minute freshness bound, and pushes must keep
 * coming after the first lease ends. Simulated time on a clock the hub and ingestion-service share; the test
 * drives the poll loop. {@code ingestion.push}: push-only ❌ | push-fallback (a poll every 30 min, which renews
 * the lease when it ends within the hour).
 */
abstract class PushContract extends SystemTest {

    private final TestClock clock = new TestClock(Instant.now());

    protected abstract String push();

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.bean(Service.PUBLISHERS, clock).bean(Service.INGESTION, clock)
                .set(Service.INGESTION, "ingestion.scheduler", false)
                .set(Service.INGESTION, "ingestion.push.option", push())
                .set(Service.INGESTION, "ingestion.push.fallback", "30m")
                .set(Service.INGESTION, "ingestion.push.lease-seconds", Duration.ofHours(2).toSeconds())
                .set(Service.INGESTION, "ingestion.push.renew-before", "1h")
                .set(Service.INGESTION, "ingestion.polling.high", "5m")
                .set(Service.INGESTION, "ingestion.polling.medium", "15m")
                .set(Service.INGESTION, "ingestion.polling.low", "2h");
    }

    @Test
    void aPushedArticleArrivesWithoutAPoll() {
        var publisher = subscribedPublisher();
        long requests = newsroom.stats(publisher).get("feedRequests").asLong();

        newsroom.publish(publisher, story("Pushed"));

        assertThat(article(publisher, "Pushed")).as("found the moment it was published")
                .hasValueSatisfying(a -> assertThat(a.get("discoveredVia").asString()).isEqualTo("push"));
        assertThat(newsroom.stats(publisher).get("feedRequests").asLong()).as("feed requests").isEqualTo(requests);
    }

    @Test
    void aLostPushIsFoundWithinThirtyMinutes() {
        var publisher = subscribedPublisher();
        newsroom.dropPushes(publisher, 1);

        newsroom.publish(publisher, story("Lost in transit"));
        assertThat(newsroom.stats(publisher).get("pushesDropped").asLong()).isEqualTo(1);
        run(Duration.ofMinutes(30));

        assertThat(article(publisher, "Lost in transit")).as("the article whose push the hub lost, 30 minutes on")
                .isPresent();
    }

    @Test
    void pushesKeepComingAfterTheFirstLeaseEnds() {
        var publisher = subscribedPublisher();

        run(Duration.ofHours(3));
        newsroom.publish(publisher, story("Three hours later"));

        assertThat(article(publisher, "Three hours later")).as("pushed at once, the first 2-hour lease long gone")
                .hasValueSatisfying(a -> assertThat(a.get("discoveredVia").asString()).isEqualTo("push"));
    }

    /**
     * A WebSub publisher with a daily's history (six stories a day: polled every 15 minutes), whose first poll found
     * the hub and whose subscription the hub has verified. Then 16 minutes pass, so the poll planned before the
     * subscription was active has happened: from here on it is polled as a pushing publisher.
     */
    private String subscribedPublisher() {
        var publisher = newPublisher(newRegion(), true, "pushy");
        var history = new ArrayList<Draft>();
        for (int i = 1; i <= 6; i++) {
            history.add(new Draft("Earlier " + i, null, clock.instant().minus(Duration.ofHours(4L * i - 3)), false));
        }
        newsroom.publish(publisher, history);
        system.bean(Service.INGESTION, Poller.class).pollDue();
        await().atMost(Duration.ofSeconds(10)).until(() -> "ACTIVE".equals(
                ingestion.publisher(publisher).get("pushState").asString()));
        run(Duration.ofMinutes(16));
        return publisher;
    }

    /** Moves the shared clock on a minute at a time, running the poll loop after each minute. */
    private void run(Duration duration) {
        var poller = system.bean(Service.INGESTION, Poller.class);
        for (var t = Duration.ZERO; t.compareTo(duration) < 0; t = t.plusMinutes(1)) {
            clock.advance(Duration.ofMinutes(1));
            poller.pollDue();
        }
        // A renewal is verified asynchronously (the hub calls back): let every verification finish first.
        await().atMost(Duration.ofSeconds(5)).pollInterval(Duration.ofMillis(50)).until(newsroom::hubIdle);
    }

    private Optional<JsonNode> article(String publisher, String title) {
        return ingestion.articles(publisher).stream().filter(a -> a.get("title").asString().equals(title))
                .findFirst();
    }

    private Draft story(String title) {
        return new Draft(title, null, clock.instant(), false);
    }
}
