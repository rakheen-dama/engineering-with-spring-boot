package com.engineeringwithspringboot.scalingwrites.unknown;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.scalingwrites.ScalingWritesIntegrationTest;
import com.engineeringwithspringboot.scalingwrites.engagement.EngagementStrategy;
import com.engineeringwithspringboot.scalingwrites.engagement.WriteResult;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * A queued strategy acknowledges before it can check that the post exists. Such a like must
 * still not disappear: the writer parks it in {@code unknown_post_events}.
 */
@ScalingWritesIntegrationTest
class UnknownPostTest {

    @Autowired
    Map<String, EngagementStrategy> strategies;

    @Autowired
    JdbcClient jdbc;

    @ParameterizedTest
    @ValueSource(strings = {"queued", "batch-memory", "batch-log", "shed", "hot-split"})
    void anAcknowledgedLikeOnAMissingPostIsParked_notLost(String strategy) {
        long missing = 9_000_000_000L + ThreadLocalRandom.current().nextLong(1_000_000_000L);

        assertThat(strategies.get(strategy).like(missing)).isEqualTo(WriteResult.ACCEPTED);

        await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> assertThat(jdbc.sql(
                        "SELECT coalesce(sum(events), 0) FROM unknown_post_events WHERE post_id = ? AND kind = 'like'")
                .param(missing).query(Long.class).single())
                .as("parked likes for missing post %d", missing).isEqualTo(1L));
    }
}
