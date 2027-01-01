package com.engineeringwithspringboot.showcase.topk.loancounter.reading;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.topk.loancounter.support.App;
import com.engineeringwithspringboot.showcase.topk.loancounter.support.Counter;
import com.engineeringwithspringboot.showcase.topk.loancounter.support.Desks;
import com.engineeringwithspringboot.showcase.topk.loancounter.support.Kafka;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.config.ConfigResource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** From Kafka into the four shards, with the whole service. */
class ReadingTest {

    private Counter counter;
    private Desks desks;
    private App app;

    @BeforeEach
    void start() {
        counter = new Counter(Kafka.shared());
        desks = new Desks(counter.kafka, counter.topic);
        app = counter.app();
    }

    @AfterEach
    void stop() {
        app.close();
        desks.close();
    }

    /** The lesson's baseline. Titles go to all four shards, each to one. */
    @Test
    void everyLoanOnce() {
        for (int i = 0; i < 200; i++) {
            desks.handIn("t" + i, "t" + i % 7, "popular", "popular");
        }
        counter.assertExact(desks);
        assertThat(counter.ever()).containsEntry("popular", 400L);
        assertThat(counter.sum("SELECT count(*) FROM loans_ever")).isEqualTo(201);
        for (int shard = 0; shard < 4; shard++) {
            assertThat(Counter.ever(counter.shard(shard))).as("shard " + shard).hasSizeGreaterThan(20);
        }
    }

    /** The lesson's episode 11: again at once, again later, and spread over the shards. Repeats are counted as requests. */
    @Test
    void theSameRequestAgain() {
        var titles = List.of("a", "b", "c", "d", "e", "f", "g", "h", "a").toArray(String[]::new);
        var request = desks.handIn(titles);
        desks.handIn(request);
        counter.assertExact(desks);
        desks.handIn(request);
        desks.handIn(titles);
        counter.assertExact(desks);
        assertThat(counter.ever()).containsEntry("a", 4L);
        assertThat(counter.sum("SELECT repeats FROM tallies")).isEqualTo(2);
    }

    /** Position and mark move without loans, past what an aborted transaction left behind. */
    @Test
    void nothingToCount() {
        var producer = desks.producer();
        producer.beginTransaction();
        desks.send(producer, desks.request("a", "b", "c", "d", "e", "f", "g", "h"));
        producer.flush();
        producer.abortTransaction();
        counter.awaitCounted();
        assertThat(counter.ever()).isEmpty();
        assertThat(counter.positions().stream().mapToLong(position -> position.nextOffset()).sum()).as("8 records and the markers").isGreaterThan(8);
        counter.awaitCounted();
        counter.awaitCounted();
    }

    /** While a transaction is open, nobody can read past it: the mark stands still, whatever is committed behind it. */
    @Test
    void anOpenTransactionHoldsTheMark() throws Exception {
        counter.awaitCounted();
        var held = desks.request("held");
        try (var others = new Desks(counter.kafka, counter.topic)) {
            var producer = desks.producer();
            producer.beginTransaction();
            desks.send(producer, held);
            producer.flush();
            var began = Instant.now();
            others.handIn("held");                                  // on the same partition, and answered
            await().during(Duration.ofSeconds(4)).atMost(Duration.ofSeconds(6)).until(() -> counter.countedUpTo().isBefore(began.plusMillis(250)));
            assertThat(counter.ever()).isEmpty();
            producer.commitTransaction();
            desks.accept(held);
        }
        counter.awaitCounted();
        assertThat(counter.ever()).isEqualTo(Map.of("held", 2L));
    }

    /** Gap 1: neither a record that can't be read nor a date that Postgres refuses stops the others. */
    @Test
    void whatCannotBeCounted() {
        var producer = desks.producer();
        producer.beginTransaction();
        producer.send(new ProducerRecord<>(counter.topic, "a", "not a loan"));
        producer.send(new ProducerRecord<>(counter.topic, "a", null));
        producer.commitTransaction();
        desks.handIn(desks.requestAt("0000-01-01T00:00:00.000Z", "a"));
        desks.handIn("a", "b");
        counter.awaitCounted();
        assertThat(counter.ever()).isEqualTo(Map.of("a", 1L, "b", 1L));
        assertThat(counter.sum("SELECT count(*) FROM set_aside WHERE reason = 'unreadable'")).isEqualTo(2);
        assertThat(counter.sum("SELECT count(*) FROM set_aside WHERE reason = 'refused-by-database'")).isEqualTo(1);
    }

    /** What was read is written before it goes, and the next one goes on there. */
    @Test
    void aCleanStop() {
        counter.awaitCounted();
        for (int i = 0; i < 50; i++) {
            desks.handIn("t" + i);
        }
        app.close();
        app = counter.app();
        for (int i = 0; i < 50; i++) {
            desks.handIn("t" + i);
        }
        counter.assertExact(desks);
    }

    @Test
    void theTopicsAreAsAgreed() throws Exception {
        counter.awaitCounted();
        assertThat(partitions(counter.topic)).isEqualTo(4);
        assertThat(settings(counter.topic)).containsEntry("retention.ms", "1209600000").containsEntry("cleanup.policy", "delete");
        assertThat(partitions(counter.topic + ".snapshots")).isEqualTo(1);
        assertThat(settings(counter.topic + ".snapshots")).containsEntry("cleanup.policy", "compact").containsEntry("segment.bytes", "16777216")
                .containsEntry("segment.ms", "60000").containsEntry("max.message.bytes", "1048576");
    }

    private int partitions(String topic) throws ExecutionException, InterruptedException {
        try (var admin = counter.kafka.admin()) {
            return admin.describeTopics(List.of(topic)).allTopicNames().get().get(topic).partitions().size();
        }
    }

    private Map<String, String> settings(String topic) throws ExecutionException, InterruptedException {
        var resource = new ConfigResource(ConfigResource.Type.TOPIC, topic);
        try (var admin = counter.kafka.admin()) {
            var settings = new java.util.HashMap<String, String>();
            admin.describeConfigs(List.of(resource)).all().get().get(resource).entries().forEach(entry -> settings.put(entry.name(), entry.value()));
            return settings;
        }
    }
}
