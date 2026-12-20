package com.engineeringwithspringboot.newsfeed.systemtests.ep07;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.newsfeed.systemtests.support.Service;
import com.engineeringwithspringboot.newsfeed.systemtests.support.SystemTest;
import com.engineeringwithspringboot.newsfeed.systemtests.support.SystemUnderTest;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

/**
 * Fetching on read moves the load to the celebrity's own posts: one partition, asked by every follower. The first page
 * is the same for all of them, so feed-service keeps it for a few seconds.
 */
class CelebrityReadsTest extends SystemTest {

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.FOLLOWS, "follows.celebrity-threshold", 50)
                .set(Service.FEED, "feed.celebrity-posts-ttl", "1m");
    }

    @Test
    void manyFollowersReadingAtOnceCostOneQueryOfTheCelebritysPosts() {
        var fans = audience("fan", 60, "star");
        IntStream.range(0, 5).forEach(i -> post("star", "s" + i));
        eventually("the star is fetched", () -> top("fan0", 5).size(), 5);

        var before = system.requests();
        fans.forEach(fan -> assertThat(top(fan, 5)).hasSize(5));
        long queries = system.requestsSince(before).getOrDefault("Query posts", 0L);
        System.out.printf("episode 7: %d queries of posts for the first page of %d followers%n", queries, fans.size());
        assertThat(queries).isLessThanOrEqualTo(1);
    }
}
