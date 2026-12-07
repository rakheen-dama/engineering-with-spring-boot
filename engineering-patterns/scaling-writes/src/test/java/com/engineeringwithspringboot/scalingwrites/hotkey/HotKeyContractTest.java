package com.engineeringwithspringboot.scalingwrites.hotkey;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.scalingwrites.EngagementContractSupport;
import com.engineeringwithspringboot.scalingwrites.Race;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ExecutionException;
import java.util.stream.Collectors;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.OffsetSpec;
import org.apache.kafka.common.TopicPartition;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Episode 8. 10,000 likes, 90% of them on one viral post. No partition may carry more than a
 * quarter of them (counted from Kafka's own end offsets), every like must be counted, and the
 * ordinary posts must not pay for the split (no slot rows).
 */
public abstract class HotKeyContractTest extends EngagementContractSupport {

    static final int HOT_LIKES = 9_000;
    static final int COLD_POSTS = 100;
    static final int COLD_LIKES_EACH = 10;
    static final double MAX_PARTITION_SHARE = 0.25;

    @Autowired
    Admin admin;

    protected abstract String topic();

    @Test
    void aViralPostIsSpreadOverPartitions_andEveryLikeIsCounted() throws Exception {
        long hot = createPosts(1).getFirst();
        var cold = createPosts(COLD_POSTS);
        var likes = new ArrayList<Long>(Collections.nCopies(HOT_LIKES, hot));
        cold.forEach(post -> likes.addAll(Collections.nCopies(COLD_LIKES_EACH, post)));
        Collections.shuffle(likes, new Random(7));

        var before = endOffsets();
        var outcomes = Race.run(likes.size(), i -> strategy().like(likes.get(i)));
        assertThat(Race.failures(outcomes)).as("likes rejected").isZero();
        var after = endOffsets();

        var perPartition = after.entrySet().stream().collect(Collectors.toMap(
                e -> e.getKey().partition(), e -> e.getValue() - before.getOrDefault(e.getKey(), 0L)));
        long busiest = perPartition.values().stream().mapToLong(Long::longValue).max().orElseThrow();
        System.out.printf("[%s] likes per partition %s%n", strategyKey(), perPartition);

        assertThat((double) busiest / likes.size())
                .as("busiest partition's share of %d likes (per partition: %s)", likes.size(), perPartition)
                .isLessThanOrEqualTo(MAX_PARTITION_SHARE);
        await().atMost(Duration.ofSeconds(60)).untilAsserted(() -> {
            assertThat(strategy().likes(hot)).as("likes on the viral post").isEqualTo(HOT_LIKES);
            assertThat(cold).allSatisfy(post ->
                    assertThat(strategy().likes(post)).as("likes on post %d", post).isEqualTo(COLD_LIKES_EACH));
        });
        assertThat(jdbc.sql("SELECT count(*) FROM post_like_slots WHERE post_id = ANY(?)")
                .param(cold.toArray(Long[]::new)).query(Long.class).single())
                .as("slot rows for ordinary posts").isZero();
    }

    private Map<TopicPartition, Long> endOffsets() throws ExecutionException, InterruptedException {
        int partitions = admin.describeTopics(java.util.List.of(topic())).allTopicNames().get()
                .get(topic()).partitions().size();
        var request = new java.util.HashMap<TopicPartition, OffsetSpec>();
        for (int p = 0; p < partitions; p++) request.put(new TopicPartition(topic(), p), OffsetSpec.latest());
        return admin.listOffsets(request).all().get().entrySet().stream()
                .collect(Collectors.toMap(Map.Entry::getKey, e -> e.getValue().offset()));
    }
}
