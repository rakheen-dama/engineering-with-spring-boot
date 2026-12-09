package com.engineeringwithspringboot.kafka.exactlyonce;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.engineeringwithspringboot.kafka.KafkaIntegrationTest;
import com.engineeringwithspringboot.kafka.Producers;
import com.engineeringwithspringboot.kafka.Topics;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.errors.ProducerFencedException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;

import java.time.Duration;
import java.util.Map;
import java.util.UUID;

/**
 * Episode 10, the other half of exactly-once: an instance that was presumed dead (a long GC pause, a network
 * partition) wakes up after its replacement started with the same transactional.id. Kafka has bumped the
 * epoch for that id, so the zombie's commit is refused and nothing it wrote becomes visible.
 */
@KafkaIntegrationTest
class ZombieFencingTest {

    @Autowired Topics topics;
    @Value("${spring.kafka.bootstrap-servers}") String bootstrapServers;

    @Test
    void theOldInstanceCannotCommitOnceItsReplacementHasStarted() throws Exception {
        String topic = "ep10-zombie-" + UUID.randomUUID();
        topics.create(topic, 1);
        var settings = Map.<String, Object>of(ProducerConfig.TRANSACTIONAL_ID_CONFIG, "confirmations-" + topic);

        var zombie = Producers.create(bootstrapServers, settings);
        zombie.initTransactions();
        zombie.beginTransaction();
        zombie.send(new ProducerRecord<>(topic, "parcel-1", "from the zombie")).get();

        try (var replacement = Producers.create(bootstrapServers, settings)) {
            replacement.initTransactions();   // fences the zombie and aborts its open transaction
            replacement.beginTransaction();
            replacement.send(new ProducerRecord<>(topic, "parcel-1", "from the replacement"));
            replacement.commitTransaction();
        }

        assertThatThrownBy(zombie::commitTransaction).isInstanceOf(ProducerFencedException.class);
        zombie.close(Duration.ZERO);
        assertThat(topics.readAll(topic)).extracting(r -> r.value()).containsExactly("from the replacement");
    }
}
