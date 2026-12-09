package com.engineeringwithspringboot.kafka.keys;

import com.engineeringwithspringboot.kafka.parcels.ParcelScan;
import org.apache.kafka.clients.producer.RecordMetadata;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import org.springframework.stereotype.Component;

import java.util.concurrent.CompletableFuture;

/**
 * ❌ No key. The producer fills a batch for one partition, then moves to the next ("sticky" partitioning),
 * so the four scans of one parcel can land on different partitions. Kafka only orders records within a
 * partition: across partitions, "delivered" can be read before "out for delivery".
 */
@Component("unkeyed")
class Unkeyed implements ScanPublisher {

    private final KafkaTemplate<String, String> kafka;

    Unkeyed(KafkaTemplate<String, String> kafka) {
        this.kafka = kafka;
    }

    @Override
    public CompletableFuture<RecordMetadata> publish(String topic, ParcelScan scan) {
        return kafka.send(topic, scan.toJson()).thenApply(SendResult::getRecordMetadata);
    }
}
