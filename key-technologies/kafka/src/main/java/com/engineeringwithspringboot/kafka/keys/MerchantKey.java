package com.engineeringwithspringboot.kafka.keys;

import com.engineeringwithspringboot.kafka.parcels.ParcelScan;
import org.apache.kafka.clients.producer.RecordMetadata;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import org.springframework.stereotype.Component;

import java.util.concurrent.CompletableFuture;

/**
 * ❌ Keyed by merchant. A parcel's scans stay in order (same merchant, same partition), but every parcel of
 * the biggest shop goes to one partition: one broker and one consumer do most of the work, however many
 * partitions the topic has.
 */
@Component("merchant-key")
class MerchantKey implements ScanPublisher {

    private final KafkaTemplate<String, String> kafka;

    MerchantKey(KafkaTemplate<String, String> kafka) {
        this.kafka = kafka;
    }

    @Override
    public CompletableFuture<RecordMetadata> publish(String topic, ParcelScan scan) {
        return kafka.send(topic, scan.merchantId(), scan.toJson()).thenApply(SendResult::getRecordMetadata);
    }
}
