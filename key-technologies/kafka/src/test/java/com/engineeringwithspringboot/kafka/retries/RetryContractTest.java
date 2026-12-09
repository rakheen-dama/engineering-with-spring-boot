package com.engineeringwithspringboot.kafka.retries;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.kafka.KafkaCluster;
import com.engineeringwithspringboot.kafka.KafkaIntegrationTest;
import com.engineeringwithspringboot.kafka.Producers;
import com.engineeringwithspringboot.kafka.Topics;
import com.engineeringwithspringboot.kafka.parcels.ParcelScan;
import com.engineeringwithspringboot.kafka.parcels.Status;
import eu.rekawek.toxiproxy.ToxiproxyClient;
import eu.rekawek.toxiproxy.model.ToxicDirection;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.testcontainers.containers.Network;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.toxiproxy.ToxiproxyContainer;

import java.time.Duration;
import java.util.*;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/**
 * Episode 5. The producer talks to a single broker through Toxiproxy. A toxic holds back everything the
 * broker sends (its replies) while requests still get through: the broker stores the batch, the producer
 * hears nothing, times out and retries. The topic must end up with each scan exactly once.
 */
@KafkaIntegrationTest
public abstract class RetryContractTest {

    static final String TOPIC = "retried-scans";
    static final int SCANS = 50;

    @Autowired Map<String, RetryPolicy> strategies;

    Network network;
    ToxiproxyContainer toxiproxy;
    KafkaContainer kafka;
    Admin admin;

    protected abstract String strategy();

    @BeforeEach
    void start() {
        network = Network.newNetwork();
        toxiproxy = new ToxiproxyContainer("ghcr.io/shopify/toxiproxy:2.13.0").withNetwork(network);
        toxiproxy.start();
        kafka = new KafkaContainer(KafkaCluster.IMAGE)
                .withNetwork(network)
                // A listener for clients that come through the proxy: it advertises the proxy's address.
                .withListener("kafka:19092", () -> toxiproxy.getHost() + ":" + toxiproxy.getMappedPort(8666));
        kafka.start();
        // The test's own view of the broker goes straight to it, not through the proxy.
        admin = Admin.create(Map.of(AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, kafka.getBootstrapServers()));
    }

    @AfterEach
    void stop() {
        admin.close(Duration.ZERO);
        kafka.stop();
        toxiproxy.stop();
        network.close();
    }

    @Test
    void aRetriedWriteIsStoredOnce() throws Exception {
        admin.createTopics(List.of(new NewTopic(TOPIC, 1, (short) 1))).all().get();
        var proxy = new ToxiproxyClient(toxiproxy.getHost(), toxiproxy.getControlPort())
                .createProxy("kafka", "0.0.0.0:8666", "kafka:19092");
        var topics = new Topics(admin, kafka.getBootstrapServers());

        var settings = new HashMap<>(strategies.get(strategy()).producerSettings());
        // Test harness only: a missing reply counts as lost after 3 s (default 30 s).
        settings.put(ProducerConfig.REQUEST_TIMEOUT_MS_CONFIG, 3_000);
        settings.put(ProducerConfig.DELIVERY_TIMEOUT_MS_CONFIG, 60_000);
        String viaProxy = toxiproxy.getHost() + ":" + toxiproxy.getMappedPort(8666);

        try (var producer = Producers.create(viaProxy, settings)) {
            var warmUp = ParcelScan.of("parcel-0", "shop-1", Status.PICKED_UP);
            producer.send(new ProducerRecord<>(TOPIC, warmUp.parcelId(), warmUp.toJson())).get(30, TimeUnit.SECONDS);

            // From now on the broker's replies are held back; requests still reach it.
            var lostReplies = proxy.toxics().timeout("hold-replies", ToxicDirection.DOWNSTREAM, 0);
            var sent = new ArrayList<Future<?>>();
            for (int i = 1; i <= SCANS; i++) {
                var scan = ParcelScan.of("parcel-" + i, "shop-1", Status.PICKED_UP);
                sent.add(producer.send(new ProducerRecord<>(TOPIC, scan.parcelId(), scan.toJson())));
            }
            // The broker has written the batch (its end offset says so), and the producer has given up waiting
            // and sent it again (its own record-retry-total metric says so).
            await().atMost(Duration.ofSeconds(30)).until(() -> topics.endOffsets(TOPIC).get(0) >= SCANS + 1);
            await().atMost(Duration.ofSeconds(30)).until(() -> retries(producer) > 0);
            lostReplies.remove();

            for (var f : sent) f.get(60, TimeUnit.SECONDS);
            System.out.printf("%s: producer retried %.0f record(s)%n", strategy(), retries(producer));
        }

        var stored = topics.readAll(TOPIC).stream().map(r -> ParcelScan.fromJson(r.value()).eventId()).toList();
        assertThat(stored.size() - new HashSet<>(stored).size())
                .as("scans stored twice: the topic holds %d records for %d sends (end offset %s)",
                        stored.size(), SCANS + 1, topics.endOffsets(TOPIC))
                .isZero();
    }

    private static double retries(KafkaProducer<String, String> producer) {
        return producer.metrics().entrySet().stream()
                .filter(e -> e.getKey().name().equals("record-retry-total") && e.getKey().group().equals("producer-metrics"))
                .mapToDouble(e -> (double) e.getValue().metricValue())
                .sum();
    }
}
