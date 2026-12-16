package com.engineeringwithspringboot.newsaggregator.systemtests.ep04;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.newsaggregator.ingestion.poll.Poller;
import com.engineeringwithspringboot.newsaggregator.systemtests.support.Newsroom.Draft;
import com.engineeringwithspringboot.newsaggregator.systemtests.support.Service;
import com.engineeringwithspringboot.newsaggregator.systemtests.support.SystemTest;
import com.engineeringwithspringboot.newsaggregator.systemtests.support.SystemUnderTest;
import com.engineeringwithspringboot.newsaggregator.systemtests.support.TestClock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Episode 4: finding articles by polling. An article must be in the feed within 30 minutes of publication; and
 * every poll is a request to a publisher's server, which they pay for and may block. Six simulated hours, on a
 * clock the publishers and ingestion-service share (the test drives the poll loop minute by minute): two wire
 * services publishing every 20 minutes, three dailies every 3 hours, five weeklies (one story in the six hours).
 * {@code ingestion.polling}: fixed-slow ❌ (every 3 h) | fixed-fast ❌ (every 5 min) | tiered-conditional.
 */
abstract class PollingContract extends SystemTest {

    private static final Duration RUN = Duration.ofHours(6);

    /** A publisher in the simulation: how often it publishes, and whether it is low-volume. */
    private record Source(String id, Duration every, Duration firstAt, boolean daily) {
    }

    /** One article: when it was published, and when ingestion-service first saw it. */
    private record Found(String publisher, Instant publishedAt, Instant discoveredAt, boolean daily) {

        Duration late() {
            return Duration.between(publishedAt, discoveredAt);
        }
    }

    private final TestClock clock = new TestClock(Instant.now());
    private final List<Source> sources = new ArrayList<>();
    private final Map<String, Integer> changes = new LinkedHashMap<>();
    private final List<Found> found = new ArrayList<>();

    protected abstract String polling();

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.bean(Service.PUBLISHERS, clock).bean(Service.INGESTION, clock)
                .set(Service.INGESTION, "ingestion.scheduler", false)
                .set(Service.INGESTION, "ingestion.polling.option", polling())
                .set(Service.INGESTION, "ingestion.polling.slow", "3h")
                .set(Service.INGESTION, "ingestion.polling.fast", "5m")
                .set(Service.INGESTION, "ingestion.polling.high", "5m")
                .set(Service.INGESTION, "ingestion.polling.medium", "15m")
                .set(Service.INGESTION, "ingestion.polling.low", "2h");
    }

    @BeforeAll
    void simulateSixHours() {
        var region = newRegion();
        var start = clock.instant();
        for (int i = 0; i < 2; i++) {
            sources.add(new Source(newPublisher(region, false, "wire"), Duration.ofMinutes(20), Duration.ofMinutes(20),
                    true));
        }
        for (int i = 0; i < 3; i++) {
            sources.add(new Source(newPublisher(region, false, "daily"), Duration.ofHours(3),
                    Duration.ofMinutes(60 + 7 * i), true));
        }
        for (int i = 0; i < 5; i++) {
            sources.add(new Source(newPublisher(region, false, "weekly"), RUN.plusHours(1),
                    Duration.ofMinutes(150 + 11 * i), false));
        }
        for (var source : sources) {
            seedHistory(source, start);
            changes.put(source.id(), 0);
        }
        var poller = system.bean(Service.INGESTION, Poller.class);
        for (var minute = Duration.ZERO; minute.compareTo(RUN) <= 0; minute = minute.plusMinutes(1)) {
            for (var source : sources) {
                var since = minute.minus(source.firstAt());
                if (!since.isNegative() && since.toSeconds() % source.every().toSeconds() == 0) {
                    newsroom.publish(source.id(), noImage("Story at +" + minute.toMinutes() + "m", clock.instant()));
                    changes.merge(source.id(), 1, Integer::sum);
                }
            }
            poller.pollDue();
            clock.advance(Duration.ofMinutes(1));
        }
        for (var source : sources) {
            for (var article : ingestion.articles(source.id())) {
                var publishedAt = Instant.parse(article.get("publishedAt").asString());
                if (!publishedAt.isBefore(start)) {
                    found.add(new Found(source.id(), publishedAt, Instant.parse(article.get("discoveredAt").asString()),
                            source.daily()));
                }
            }
        }
    }

    /** The run's numbers, for the README: what each kind of publisher saw, and how late articles were found. */
    @AfterAll
    void report() {
        System.out.printf("%n[ep04] polling=%s, %d simulated hours%n", polling(), RUN.toHours());
        System.out.printf("[ep04] %-8s %9s %5s %12s %14s%n", "kind", "requests", "304s", "body bytes", "latest (min)");
        for (var kind : List.of("wire", "daily", "weekly")) {
            long requests = 0;
            long notModified = 0;
            long bytes = 0;
            for (var source : sources.stream().filter(s -> s.id().startsWith(kind)).toList()) {
                var stats = newsroom.stats(source.id());
                requests += stats.get("feedRequests").asLong();
                notModified += stats.get("notModified").asLong();
                bytes += stats.get("feedBytes").asLong();
            }
            long latest = found.stream().filter(f -> f.publisher().startsWith(kind))
                    .mapToLong(f -> f.late().toMinutes()).max().orElse(0);
            System.out.printf("[ep04] %-8s %9d %5d %12d %14d%n", kind, requests, notModified, bytes, latest);
        }
    }

    @Test
    void articlesFromPublishersThatPublishDailyOrMoreAreFoundWithin30Minutes() {
        var daily = found.stream().filter(Found::daily).toList();
        assertThat(daily).as("articles published during the run by wire services and dailies").hasSize(2 * 18 + 3 * 2);
        assertThat(daily).as("found later than 30 minutes after publication")
                .filteredOn(f -> f.late().compareTo(Duration.ofMinutes(30)) > 0)
                .extracting(f -> f.publisher() + " " + f.late().toMinutes() + " min late").isEmpty();
    }

    @Test
    void everyArticleIsFoundWithinThreeHours() {
        assertThat(found).as("found later than 3 hours after publication")
                .filteredOn(f -> f.late().compareTo(Duration.ofHours(3)) > 0)
                .extracting(f -> f.publisher() + " " + f.late().toMinutes() + " min late").isEmpty();
    }

    @Test
    void aWeeklyPublisherIsAskedForItsFeedAtMostOnceAnHour() {
        for (var source : sources.stream().filter(s -> !s.daily()).toList()) {
            assertThat(newsroom.stats(source.id()).get("feedRequests").asLong())
                    .as("requests to %s, a weekly, in %d hours", source.id(), RUN.toHours())
                    .isLessThanOrEqualTo(RUN.toHours());
        }
    }

    @Test
    void aFeedIsDownloadedInFullOnlyWhenItChanged() {
        for (var source : sources) {
            var stats = newsroom.stats(source.id());
            long full = stats.get("feedRequests").asLong() - stats.get("notModified").asLong();
            assertThat(full).as("full downloads of %s's feed (changes during the run: %d, plus the first download)",
                    source.id(), changes.get(source.id())).isLessThanOrEqualTo(changes.get(source.id()) + 1);
        }
    }

    /** What each publisher's feed showed before the run: the history its tier is judged by. */
    private void seedHistory(Source source, Instant start) {
        var history = new ArrayList<Draft>();
        var step = source.daily() ? source.every() : Duration.ofDays(2);
        for (int i = 1; i <= 40; i++) {
            history.add(new Draft("Earlier story " + i, null, start.minus(step.multipliedBy(i)), false));
        }
        newsroom.publish(source.id(), history);
    }

    private static Draft noImage(String title, Instant at) {
        return new Draft(title, null, at, false);
    }
}
