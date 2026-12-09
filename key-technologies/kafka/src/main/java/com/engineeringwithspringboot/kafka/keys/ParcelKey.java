package com.engineeringwithspringboot.kafka.keys;

import com.engineeringwithspringboot.kafka.parcels.ParcelScan;
import org.apache.kafka.clients.producer.RecordMetadata;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import org.springframework.stereotype.Component;

import java.util.concurrent.CompletableFuture;

/**
 * Keyed by parcel: the smallest unit that needs ordering. partition = murmur2(key) % partitions, so all of a
 * parcel's scans share a partition (in order), and millions of parcels spread evenly over the partitions.
 */
@Component("parcel-key")
class ParcelKey implements ScanPublisher {

    private final KafkaTemplate<String, String> kafka;

    ParcelKey(KafkaTemplate<String, String> kafka) {
        this.kafka = kafka;
    }

    @Override
    public CompletableFuture<RecordMetadata> publish(String topic, ParcelScan scan) {
        return kafka.send(topic, scan.parcelId(), scan.toJson()).thenApply(SendResult::getRecordMetadata);
    }
}
