package com.engineeringwithspringboot.newsaggregator.systemtests.ep03;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.newsaggregator.systemtests.support.Newsroom.Draft;
import com.engineeringwithspringboot.newsaggregator.systemtests.support.Service;
import com.engineeringwithspringboot.newsaggregator.systemtests.support.SystemTest;
import com.engineeringwithspringboot.newsaggregator.systemtests.support.SystemUnderTest;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/**
 * Episode 3: feed pages in well under 200 ms for 100M readers means not asking Postgres for each one: a region's
 * feed is the same list for every reader in it. Two requirements pull against each other: reads served from
 * memory (no database query for a cached page) and freshness (a new article is on the first page within seconds,
 * not when a cache expires). Pages past the cache's last article must still continue exactly.
 * {@code feed.cache}: none ❌ | ttl ❌ | precomputed. The cache holds 20 articles per region here.
 */
abstract class FeedCacheContract extends SystemTest {

    private static final int CACHE_SIZE = 20;

    protected abstract String cache();

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.FEED, "feed.cache", cache()).set(Service.FEED, "feed.pagination", "keyset")
                .set(Service.FEED, "feed.cache-size", CACHE_SIZE);
    }

    @Test
    void aNewArticleIsOnTheFirstPageWithinSeconds() {
        var region = newRegion();
        var publisher = newPublisher(region, false);
        newsroom.publish(publisher, drafts(5, Instant.now().minus(Duration.ofHours(1))));
        awaitReceived(region, 5);
        assertThat(api.firstPage(region, 10)).hasSize(5);

        newsroom.publish(publisher, Draft.titled("Breaking"));

        assertThat(await().atMost(Duration.ofSeconds(10)).pollInterval(Duration.ofMillis(200)).until(
                () -> titles(api.firstPage(region, 10)), titles -> titles.contains("Breaking")))
                .as("readers see the new article within seconds of it being ingested").first().isEqualTo("Breaking");
    }

    @Test
    void cachedPagesCostNoDatabaseQuery() {
        var region = newRegion();
        var publisher = newPublisher(region, false);
        newsroom.publish(publisher, drafts(CACHE_SIZE, Instant.now().minus(Duration.ofHours(1))));
        awaitReceived(region, CACHE_SIZE);
        var second = api.page(region, 10, null).get("next").asString();

        long before = databaseQueries();
        for (int i = 0; i < 50; i++) {
            api.page(region, 10, null);
            api.page(region, 10, second);
        }

        assertThat(databaseQueries() - before).as("database queries for 100 reads of the two cached pages")
                .isZero();
    }

    @Test
    void scrollingPastTheCacheShowsEveryArticleOnce() {
        var region = newRegion();
        var publisher = newPublisher(region, false);
        newsroom.publish(publisher, drafts(45, Instant.now().minus(Duration.ofHours(2))));
        awaitReceived(region, 45);
        var everything = titles(api.firstPage(region, 100));
        assertThat(everything).hasSize(45);

        var scrolled = titles(api.scroll(region, 10));

        assertThat(scrolled).as("all 45 in feed order: 20 from the cache, the rest from Postgres")
                .containsExactlyElementsOf(everything);
    }

    private static List<Draft> drafts(int count, Instant newest) {
        var drafts = new ArrayList<Draft>();
        var at = newest.truncatedTo(ChronoUnit.SECONDS);
        for (int i = 0; i < count; i++) {
            drafts.add(Draft.at("Story " + i, at.minus(Duration.ofMinutes(i))));
        }
        return drafts;
    }

    private static List<String> titles(List<JsonNode> articles) {
        return articles.stream().map(a -> a.get("title").asString()).toList();
    }
}
