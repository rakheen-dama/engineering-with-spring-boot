package com.engineeringwithspringboot.scalingwrites.live;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.scalingwrites.Race;
import com.engineeringwithspringboot.scalingwrites.ScalingWritesIntegrationTest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ExecutionException;
import java.util.stream.LongStream;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.OffsetSpec;
import org.apache.kafka.common.TopicPartition;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Episode 9 (capstone). 1,000 viewers watch a live stream; 20,000 likes land on 50 comments,
 * a few of them very popular. Afterwards:
 * <ul>
 *   <li>Postgres holds the exact totals, and every viewer's screen shows them;</li>
 *   <li>the single root received at most one message per 10 likes (from Kafka's end offsets):
 *       the layers below must have done the adding up;</li>
 *   <li>consistent hashing spread the viewers evenly over the broadcast nodes.</li>
 * </ul>
 */
@ScalingWritesIntegrationTest
public abstract class LiveAggregationContractTest {

    static final int VIEWERS = 1_000;
    static final int COMMENTS = 50;
    static final int LIKES = 20_000;
    static final long MAX_ROOT_MESSAGES = LIKES / 10;
    static final double MAX_NODE_IMBALANCE = 1.3;

    @Autowired
    Map<String, LiveLikesStrategy> strategies;

    @Autowired
    BroadcastNodes broadcast;

    @Autowired
    Admin admin;

    @Autowired
    JdbcClient jdbc;

    protected abstract String strategyKey();

    @Test
    void likesAreAddedUpOnTheWay_andEveryViewerSeesTheTotals() throws Exception {
        var strategy = strategies.get(strategyKey());
        long base = System.currentTimeMillis() * 1_000;   // fresh comment and viewer ids for this run
        var viewers = LongStream.range(0, VIEWERS).mapToObj(i -> broadcast.join(base + i)).toList();

        var random = new Random(9);
        var likes = new ArrayList<Long>();
        var expected = new HashMap<Long, Long>();
        for (int i = 0; i < LIKES; i++) {
            long comment = base + (long) (COMMENTS * Math.pow(random.nextDouble(), 3));   // a few comments get most likes
            likes.add(comment);
            expected.merge(comment, 1L, Long::sum);
        }

        long rootBefore = endOffset(strategy.rootTopic());
        var outcomes = Race.run(LIKES, i -> {
            strategy.like(likes.get(i));
            return true;
        });
        assertThat(Race.failures(outcomes)).as("likes rejected").isZero();

        await().atMost(Duration.ofSeconds(60)).untilAsserted(() ->
                assertThat(stored(expected.keySet().stream().toList())).as("totals in Postgres").isEqualTo(expected));
        await().atMost(Duration.ofSeconds(30)).untilAsserted(() ->
                assertThat(viewers).allSatisfy(viewer -> expected.forEach((comment, total) ->
                        assertThat(viewer.likesOn(comment)).as("viewer %d, comment %d", viewer.id(), comment).isEqualTo(total))));
        long rootMessages = endOffset(strategy.rootTopic()) - rootBefore;

        var perNode = new long[broadcast.nodes()];
        viewers.forEach(viewer -> perNode[broadcast.nodeOf(viewer.id())]++);
        long busiestNode = LongStream.of(perNode).max().orElseThrow();
        System.out.printf("[%s] %d likes -> %d root messages; viewers per node %s%n",
                strategyKey(), LIKES, rootMessages, java.util.Arrays.toString(perNode));

        assertThat(rootMessages).as("messages the single root had to read for %d likes", LIKES)
                .isLessThanOrEqualTo(MAX_ROOT_MESSAGES);
        assertThat(busiestNode / ((double) VIEWERS / broadcast.nodes()))
                .as("busiest broadcast node vs the average")
                .isLessThanOrEqualTo(MAX_NODE_IMBALANCE);
    }

    private Map<Long, Long> stored(List<Long> comments) {
        var stored = new HashMap<Long, Long>();
        jdbc.sql("SELECT comment_id, like_count FROM live_comment_likes WHERE comment_id = ANY(?)")
                .param(comments.toArray(Long[]::new))
                .query((rs, _) -> stored.put(rs.getLong(1), rs.getLong(2))).list();
        return stored;
    }

    private long endOffset(String topic) throws ExecutionException, InterruptedException {
        var tp = new TopicPartition(topic, 0);
        return admin.listOffsets(Map.of(tp, OffsetSpec.latest())).all().get().get(tp).offset();
    }
}
