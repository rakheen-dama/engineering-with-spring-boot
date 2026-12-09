package com.engineeringwithspringboot.kafka.durability;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.kafka.KafkaCluster;
import com.engineeringwithspringboot.kafka.KafkaIntegrationTest;
import com.engineeringwithspringboot.kafka.Producers;
import com.engineeringwithspringboot.kafka.Topics;
import com.engineeringwithspringboot.kafka.parcels.ParcelScan;
import com.engineeringwithspringboot.kafka.parcels.Status;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.clients.producer.RecordMetadata;
import org.apache.kafka.common.config.ConfigResource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.Duration;
import java.util.*;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/**
 * Episode 4, on a throwaway three-node cluster (one node gets killed). Both followers are frozen
 * (docker pause), 100 scans are sent, the leader is killed with SIGKILL and the followers wake up.
 * Every scan the producer was told is stored must be readable from the new leader.
 */
@KafkaIntegrationTest
public abstract class AcksContractTest {

    static final String TOPIC = "durable-scans";
    static final int SCANS = 100;

    @Autowired Map<String, DurabilityPolicy> strategies;

    KafkaCluster cluster;
    Admin admin;

    protected abstract String strategy();

    @BeforeEach
    void cluster() {
        cluster = KafkaCluster.start(3);
        admin = Admin.create(Map.of(AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, cluster.bootstrapServers()));
    }

    @AfterEach
    void tearDown() {
        admin.close(Duration.ZERO);
        cluster.close();
    }

    @Test
    void everyAcknowledgedScanSurvivesTheLeadersDeath() throws Exception {
        var topics = new Topics(admin, cluster.bootstrapServers());
        topics.create(TOPIC, 1);   // three replicas, min.insync.replicas=2
        int leader = admin.describeTopics(List.of(TOPIC)).allTopicNames().get().get(TOPIC).partitions().getFirst().leader().id();
        var survivors = new ArrayList<>(List.of(1, 2, 3));
        survivors.remove(Integer.valueOf(leader));

        // Freeze both followers. They stay in the ISR: the leader only drops a follower after
        // replica.lag.time.max.ms (30 s) without it catching up.
        survivors.forEach(cluster::pause);
        // docker pause freezes processes, not the kernel. A fetch a follower had already parked at the leader
        // (a long poll of up to replica.fetch.wait.max.ms) would be answered with the new records into the
        // frozen follower's socket buffer, and applied on wake-up. Let every parked fetch expire first.
        Thread.sleep(fetchWaitMax(leader).plusMillis(500));

        var settings = new HashMap<>(strategies.get(strategy()).producerSettings());
        // Test harness only: give up on a dead broker's connection after 5 s instead of 30 s.
        settings.put(ProducerConfig.REQUEST_TIMEOUT_MS_CONFIG, 5_000);
        settings.put(ProducerConfig.DELIVERY_TIMEOUT_MS_CONFIG, 90_000);
        var acknowledged = new HashSet<String>();
        try (var producer = Producers.create(cluster.bootstrapServers(), settings)) {
            var sent = new LinkedHashMap<String, Future<RecordMetadata>>();
            for (int i = 0; i < SCANS; i++) {
                var scan = ParcelScan.of("parcel-" + i, "shop-1", Status.DELIVERED);
                sent.put(scan.eventId(), producer.send(new ProducerRecord<>(TOPIC, scan.parcelId(), scan.toJson())));
            }
            awaitAnswersOrStall(sent.values());
            cluster.kill(leader);                 // the leader dies with the only copy of what it has not replicated
            survivors.forEach(cluster::unpause);  // the followers wake up; one of them is elected leader

            for (var e : sent.entrySet()) {
                try {
                    e.getValue().get(120, TimeUnit.SECONDS);
                    acknowledged.add(e.getKey());
                } catch (Exception refused) {
                    // never acknowledged: the caller knows it was not stored
                }
            }
        }

        var stored = new HashSet<String>();
        for (var record : topics.readAll(TOPIC)) {
            stored.add(ParcelScan.fromJson(record.value()).eventId());
        }
        var lost = new HashSet<>(acknowledged);
        lost.removeAll(stored);
        System.out.printf("%s: %d of %d scans acknowledged, %d of them lost%n", strategy(), acknowledged.size(), SCANS, lost.size());
        assertThat(lost.size()).as("scans acknowledged to the producer but missing after the leader died: of %d acknowledged, "
                + "%d stored on the new leader (%s)", acknowledged.size(), stored.size(), leaderNow()).isZero();
        assertThat(acknowledged).as("acknowledged scans").isNotEmpty();
    }

    /** acks=1 answers at once; acks=all waits for the frozen followers. Either way, stop waiting. */
    private static void awaitAnswersOrStall(Collection<Future<RecordMetadata>> sent) {
        try {
            await().atMost(Duration.ofSeconds(3)).until(() -> sent.stream().allMatch(Future::isDone));
        } catch (org.awaitility.core.ConditionTimeoutException stalled) {
            // acks=all: the leader holds the requests until the followers have the records
        }
    }

    private Duration fetchWaitMax(int broker) throws Exception {
        var resource = new ConfigResource(ConfigResource.Type.BROKER, String.valueOf(broker));
        var config = admin.describeConfigs(List.of(resource)).all().get().get(resource);
        return Duration.ofMillis(Long.parseLong(config.get("replica.fetch.wait.max.ms").value()));
    }

    private String leaderNow() throws Exception {
        return String.valueOf(admin.describeTopics(List.of(TOPIC)).allTopicNames().get().get(TOPIC).partitions().getFirst().leader());
    }
}
