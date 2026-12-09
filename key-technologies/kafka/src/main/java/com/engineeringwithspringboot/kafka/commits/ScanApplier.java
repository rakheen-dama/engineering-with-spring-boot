package com.engineeringwithspringboot.kafka.commits;

import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecords;

/**
 * Episode 3: handles one polled batch: apply every scan to Postgres and commit the offsets back to Kafka.
 * Strategies differ in the order of those two steps, and in what a replay does.
 */
public interface ScanApplier {

    void handle(Consumer<String, String> consumer, ConsumerRecords<String, String> records);
}
