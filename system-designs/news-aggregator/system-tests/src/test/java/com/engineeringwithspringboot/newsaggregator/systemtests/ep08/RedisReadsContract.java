package com.engineeringwithspringboot.newsaggregator.systemtests.ep08;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.newsaggregator.systemtests.support.Api;
import com.engineeringwithspringboot.newsaggregator.systemtests.support.Newsroom.Draft;
import com.engineeringwithspringboot.newsaggregator.systemtests.support.RedisNodes;
import com.engineeringwithspringboot.newsaggregator.systemtests.support.Service;
import com.engineeringwithspringboot.newsaggregator.systemtests.support.SystemTest;
import com.engineeringwithspringboot.newsaggregator.systemtests.support.SystemUnderTest;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Episode 8: a breaking-news spike. Feed-service scales out (it is stateless: two instances here, behind a load
 * balancer); then every read lands on Redis, and one Redis process has a ceiling. The precomputed feeds live on a
 * primary with two replicas. Requirements: no node serves most of the reads the readers ask for (two commands per
 * page), and the feed stays up from Redis when the primary is gone (availability over consistency: a replica's
 * copy may be a moment old). {@code feed.redis.reads}: primary ❌ | replicas | near-cache.
 */
abstract class RedisReadsContract extends SystemTest {

    private Api second;

    protected abstract String reads();

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.FEED, "feed.redis.reads", reads());
    }

    @BeforeAll
    void startSecondInstance() {
        second = new Api(system.startInstance(Service.FEED, "FEED-2"));
    }

    @Test
    void noRedisNodeServesMostOfTheReads() {
        var region = regionWithArticles(30);
        var first = new Api(system.uri(Service.FEED));
        RedisNodes.resetStats();

        for (int i = 0; i < 100; i++) {
            assertThat(Api.articles(first.page(region, 10, null))).hasSize(10);
            assertThat(Api.articles(second.page(region, 10, null))).hasSize(10);
        }

        long asked = 2 * 200;       // 200 pages, each a ZRANGE and an HMGET
        assertThat(RedisNodes.reads()).as("feed-read commands per node, for 200 pages (%d commands' worth)", asked)
                .allSatisfy((node, count) -> assertThat(count).as(node).isLessThanOrEqualTo(asked * 6 / 10));
    }

    @Test
    void theFeedIsServedFromRedisWhileThePrimaryIsDown() {
        var region = regionWithArticles(30);
        var expected = api.firstPage(region, 10);
        long queries = databaseQueries();

        RedisNodes.pausePrimary();
        try {
            var during = new ArrayList<List<String>>();
            for (int i = 0; i < 5; i++) {
                during.add(api.firstPage(region, 10).stream().map(a -> a.get("id").asString()).toList());
            }
            assertThat(during).as("the first page, five times, with the Redis primary down")
                    .allSatisfy(page -> assertThat(page).containsExactlyElementsOf(
                            expected.stream().map(a -> a.get("id").asString()).toList()));
            assertThat(databaseQueries() - queries).as("feed reads that went to Postgres meanwhile").isZero();
        } finally {
            RedisNodes.unpausePrimary();
        }
    }

    private String regionWithArticles(int count) {
        var region = newRegion();
        var publisher = newPublisher(region, false, "wire");
        var drafts = new ArrayList<Draft>();
        var now = Instant.now();
        for (int i = 0; i < count; i++) {
            drafts.add(new Draft("Story " + i, null, now.minus(Duration.ofMinutes(i)), false));
        }
        newsroom.publish(publisher, drafts);
        awaitReceived(region, count);
        // The cache is written after the read model, and each replica copies the primary a moment later.
        var key = system.redisPrefix() + "feed:" + region;
        await().atMost(Duration.ofSeconds(10)).until(() -> RedisNodes.sizes(key),
                sizes -> sizes.values().stream().allMatch(size -> size == count));
        return region;
    }
}
