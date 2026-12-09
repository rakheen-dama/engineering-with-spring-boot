package com.engineeringwithspringboot.kafka;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.kafka.core.KafkaTemplate;

import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;

/**
 * Every contract creates a fresh topic and writes to it at once. A brand-new partition goes through a short
 * window where its leader does not serve it yet (UNKNOWN_TOPIC_OR_PARTITION, NOT_LEADER_OR_FOLLOWER):
 * {@link Topics#create} must wait that window out, not fail in it, and the first write must then succeed.
 */
@KafkaIntegrationTest
class TopicsTest {

    @Autowired Topics topics;
    @Autowired KafkaTemplate<String, String> kafka;

    /** 64 topics created at once by 16 threads, so the brokers are busy and the window is wide. */
    @Test
    void aJustCreatedTopicCanBeWrittenAtOnce() throws Exception {
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var start = new CountDownLatch(1);
            var created = IntStream.range(0, 16).mapToObj(t -> executor.submit(() -> {
                start.await();
                for (int i = 0; i < 4; i++) {
                    String topic = "fresh-" + UUID.randomUUID();
                    topics.create(topic, 6);
                    var stored = kafka.send(topic, "parcel-1", "PICKED_UP").get(10, TimeUnit.SECONDS);
                    assertThat(stored.getRecordMetadata().offset()).isZero();
                }
                return null;
            })).toList();
            start.countDown();
            for (var f : created) f.get();
        }
    }
}
