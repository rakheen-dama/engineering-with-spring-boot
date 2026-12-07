package com.engineeringwithspringboot.scalingwrites.kafka;

import java.util.concurrent.ExecutionException;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

/** Sends an event and returns only once Kafka has it (acks=all): only then may we say ACCEPTED. */
@Component
public class EngagementProducer {

    private final KafkaTemplate<String, String> kafka;

    public EngagementProducer(KafkaTemplate<String, String> kafka) {
        this.kafka = kafka;
    }

    /** Keyed by post: one post's events stay in order on one partition. */
    public void send(String topic, EngagementEvent event) {
        await(new ProducerRecord<>(topic, Long.toString(event.postId()), event.encode()));
    }

    /** Explicit partition and key, for posts whose events are spread on purpose (episode 8). */
    public void send(String topic, int partition, String key, EngagementEvent event) {
        await(new ProducerRecord<>(topic, partition, key, event.encode()));
    }

    public int partitions(String topic) {
        return kafka.partitionsFor(topic).size();
    }

    private void await(ProducerRecord<String, String> record) {
        try {
            kafka.send(record).get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        } catch (ExecutionException e) {
            throw new IllegalStateException("Kafka did not take the event", e.getCause());
        }
    }
}
