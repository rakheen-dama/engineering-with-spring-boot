package com.engineeringwithspringboot.showcase.topk.loancounter.reading;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.topk.loancounter.support.App;
import com.engineeringwithspringboot.showcase.topk.loancounter.support.Counter;
import com.engineeringwithspringboot.showcase.topk.loancounter.support.Desks;
import com.engineeringwithspringboot.showcase.topk.loancounter.support.Instance;
import com.engineeringwithspringboot.showcase.topk.loancounter.support.Kafka;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.apache.kafka.clients.admin.RecordsToDelete;
import org.apache.kafka.common.TopicPartition;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Gap 8: records that Kafka doesn't have any more, and topics that are others than before. */
class LostRecordsTest {

    private Counter counter;
    private Desks desks;
    private App app;

    @BeforeEach
    void start() {
        counter = new Counter(Kafka.shared());
        desks = new Desks(counter.kafka, counter.topic);
        app = counter.app();
        desks.handIn("a", "b", "c", "d", "e", "f", "g");
        counter.assertExact(desks);
    }

    @AfterEach
    void stop() {
        app.close();
        desks.close();
    }

    private List<String> gaps() {
        var gaps = new java.util.ArrayList<String>();
        for (int shard = 0; shard < 4; shard++) {
            gaps.addAll(counter.shard(shard).sql("SELECT partition || ' ' || reason FROM gaps ORDER BY id").query(String.class).list());
        }
        return gaps;
    }

    /** Down for longer than Kafka keeps records. */
    @Test
    void expiredWhileItWasDown() throws Exception {
        app.close();
        var before = counter.positions();
        desks.handIn("a", "b", "c", "d", "e", "f", "g");
        try (var admin = counter.kafka.admin()) {
            var all = new HashMap<TopicPartition, RecordsToDelete>();
            for (int partition = 0; partition < 4; partition++) {
                all.put(new TopicPartition(counter.topic, partition), RecordsToDelete.beforeOffset(-1));
            }
            admin.deleteRecords(all).all().get();
        }
        desks.handIn("a", "h");
        app = counter.app();
        counter.awaitCounted();
        assertThat(counter.ever()).isEqualTo(Map.of("a", 2L, "b", 1L, "c", 1L, "d", 1L, "e", 1L, "f", 1L, "g", 1L, "h", 1L));
        assertThat(gaps()).containsExactly("0 records-expired", "1 records-expired", "2 records-expired", "3 records-expired");
        assertThat(before).allSatisfy(position -> assertThat(counter.shard(position.partition())
                .sql("SELECT from_offset FROM gaps").query(Long.class).single()).isEqualTo(position.nextOffset()));
    }

    /** Deleted under the running service, which declares it again and reads it from its start. */
    @Test
    void deletedWhileItRuns() {
        counter.kafka.delete(counter.topic);
        try (var after = new Desks(counter.kafka, counter.topic)) {
            after.handIn("a", "b", "c", "d", "e", "f", "g");
            counter.awaitCounted();
            assertThat(counter.ever()).isEqualTo(Map.of("a", 2L, "b", 2L, "c", 2L, "d", 2L, "e", 2L, "f", 2L, "g", 2L));
        }
        assertThat(gaps()).containsExactly("0 topic-recreated", "1 topic-recreated", "2 topic-recreated", "3 topic-recreated");
    }

    /**
     * Made anew between two looks of the service (it is frozen meanwhile), and longer than the old one was. Its client would read
     * on at the old position and never say that it skipped the first ones.
     */
    @Test
    void madeAnewBehindItsBack() {
        app.close();
        try (var instance = new Instance(counter.settings("COUNTER_CREATE_TOPICS=false")).awaitReady()) {
            counter.awaitCounted();
            instance.freeze();
            counter.kafka.delete(counter.topic);
            await().atMost(Duration.ofSeconds(30)).ignoreExceptions().until(() -> {
                counter.kafka.declare(counter.topic, 4, Map.of());
                return true;
            });
            try (var after = new Desks(counter.kafka, counter.topic)) {
                for (int i = 0; i < 20; i++) {
                    after.handIn("a", "b", "c", "d", "e", "f", "g");
                }
                instance.thaw();
                counter.awaitCounted();
                assertThat(counter.ever()).isEqualTo(Map.of("a", 21L, "b", 21L, "c", 21L, "d", 21L, "e", 21L, "f", 21L, "g", 21L));
            }
            assertThat(gaps()).containsExactly("0 topic-recreated", "1 topic-recreated", "2 topic-recreated", "3 topic-recreated");
        }
    }

    /** With another number of partitions, titles would be counted on other shards than before. */
    @Test
    void anotherNumberOfPartitions() {
        app.close();
        counter.kafka.delete(counter.topic);
        await().atMost(Duration.ofSeconds(30)).ignoreExceptions().until(() -> {
            counter.kafka.declare(counter.topic, 6, Map.of());
            return true;
        });
        app = counter.app();
        try (var after = new Desks(counter.kafka, counter.topic)) {
            after.handIn("a", "b", "c", "d", "e", "f", "g");
            var reader = app.context.getBean(Reader.class);
            await().atMost(Duration.ofSeconds(20)).until(() -> reader.complaints().toString().contains("has 6 partitions, not 4"));
            assertThat(app.manage("/actuator/health/readiness").statusCode()).isEqualTo(503);
        }
        assertThat(counter.ever()).isEqualTo(desks.truth());
    }
}
