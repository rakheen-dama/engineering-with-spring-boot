package com.engineeringwithspringboot.scalingwrites.batching;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.scalingwrites.EngagementContractSupport;
import com.engineeringwithspringboot.scalingwrites.PgStats;
import com.engineeringwithspringboot.scalingwrites.Race;
import java.time.Duration;
import org.junit.jupiter.api.Test;

/**
 * Episode 4. 1,000 likes on 20 posts must cost Postgres at most a fifth as many row writes:
 * the strategy has to fold events together before they reach the database. Row writes come
 * from Postgres' own statistics, and include every write the strategy makes (offsets too).
 */
public abstract class BatchingContractTest extends EngagementContractSupport {

    static final int LIKES = 1_000;
    static final int POSTS = 20;
    static final int MAX_ROW_WRITES = LIKES / 5;

    @Test
    void likesAreFoldedTogether_beforeTheyReachTheDatabase() throws Exception {
        var posts = createPosts(POSTS);
        var before = PgStats.take(dataSource);

        var outcomes = Race.run(LIKES, i -> strategy().like(posts.get(i % POSTS)));
        assertThat(Race.failures(outcomes)).as("likes rejected").isZero();

        await().atMost(Duration.ofSeconds(60)).untilAsserted(() ->
                assertThat(posts.stream().mapToLong(post -> strategy().likes(post)).sum())
                        .as("likes counted").isEqualTo(LIKES));
        var cost = PgStats.take(dataSource).minus(before);
        System.out.printf("[%s] %d likes -> %d row writes%n", strategyKey(), LIKES, cost.rowWrites());

        assertThat(cost.rowWrites())
                .as("rows written by Postgres for %d likes on %d posts", LIKES, POSTS)
                .isLessThanOrEqualTo(MAX_ROW_WRITES);
    }
}
