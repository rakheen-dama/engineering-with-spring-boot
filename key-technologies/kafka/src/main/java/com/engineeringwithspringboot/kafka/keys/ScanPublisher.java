package com.engineeringwithspringboot.kafka.keys;

import com.engineeringwithspringboot.kafka.parcels.ParcelScan;
import org.apache.kafka.clients.producer.RecordMetadata;

import java.util.concurrent.CompletableFuture;

/** Episode 1: sends one scan. Strategies differ only in the record key, which decides the partition. */
public interface ScanPublisher {

    CompletableFuture<RecordMetadata> publish(String topic, ParcelScan scan);
}
