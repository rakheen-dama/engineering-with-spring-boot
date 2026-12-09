package com.engineeringwithspringboot.kafka.durability;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.kafka.KafkaCluster;
import com.engineeringwithspringboot.kafka.Producers;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.errors.NotEnoughReplicasException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;

/**
 * Episode 4's trade-off, documented rather than hidden: while fewer than min.insync.replicas replicas are
 * in sync, acks=all writes are refused, and acks=1 writes are still accepted. Kafka picks consistency
 * over availability for acks=all.
 *
 * The topic has two replicas (on nodes 1 and 2) so that pausing one node leaves the controller quorum
 * (nodes 1 and 3) able to shrink the ISR.
 */
class MinInSyncReplicasTest {

    static final String TOPIC = "two-copies";

    KafkaCluster cluster;
    Admin admin;

    @BeforeEach
    void cluster() {
        // A follower leaves the ISR after 5 s without catching up (default 30 s), to keep the test short.
        cluster = KafkaCluster.start(3, Map.of("KAFKA_REPLICA_LAG_TIME_MAX_MS", "5000"));
        // Short timeouts: a call that lands on the paused node fails fast and the next attempt goes elsewhere.
        admin = Admin.create(Map.of(AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, cluster.bootstrapServers(),
                AdminClientConfig.REQUEST_TIMEOUT_MS_CONFIG, 3_000,
                AdminClientConfig.DEFAULT_API_TIMEOUT_MS_CONFIG, 5_000));
    }

    @AfterEach
    void tearDown() {
        admin.close(Duration.ZERO);
        cluster.close();
    }

    @Test
    void acksAllRefusesWritesWhileOnlyOneReplicaIsInSync() throws Exception {
        admin.createTopics(List.of(new NewTopic(TOPIC, Map.of(0, List.of(1, 2)))
                .configs(Map.of("min.insync.replicas", "2")))).all().get();
        await().atMost(Duration.ofSeconds(30)).until(() -> isr().size() == 2);

        cluster.pause(2);   // the follower stops fetching; the leader drops it from the ISR
        await().atMost(Duration.ofSeconds(60)).ignoreExceptions().until(() -> isr().equals(List.of(1)));

        // retries=0 so the broker's own answer reaches the caller instead of a delivery timeout.
        try (var acksAll = Producers.create(cluster.bootstrapServers(), Map.of(
                ProducerConfig.ACKS_CONFIG, "all", ProducerConfig.RETRIES_CONFIG, 0, ProducerConfig.ENABLE_IDEMPOTENCE_CONFIG, false))) {
            assertThatThrownBy(() -> acksAll.send(new ProducerRecord<>(TOPIC, "parcel-1", "DELIVERED")).get(30, TimeUnit.SECONDS))
                    .isInstanceOf(ExecutionException.class)
                    .hasCauseInstanceOf(NotEnoughReplicasException.class);
        }
        try (var acksOne = Producers.create(cluster.bootstrapServers(), new AcksOne().producerSettings())) {
            var stored = acksOne.send(new ProducerRecord<>(TOPIC, "parcel-1", "DELIVERED")).get(30, TimeUnit.SECONDS);
            assertThat(stored.offset()).as("acks=1 accepts the write with a single copy").isGreaterThanOrEqualTo(0);
        }
        cluster.unpause(2);
    }

    private List<Integer> isr() throws Exception {
        return admin.describeTopics(List.of(TOPIC)).allTopicNames().get().get(TOPIC).partitions().getFirst()
                .isr().stream().map(n -> n.id()).sorted().toList();
    }
}
