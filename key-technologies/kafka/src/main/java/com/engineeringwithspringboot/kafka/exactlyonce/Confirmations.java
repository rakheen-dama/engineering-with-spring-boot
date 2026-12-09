package com.engineeringwithspringboot.kafka.exactlyonce;

import com.engineeringwithspringboot.kafka.parcels.ParcelScan;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.TopicPartition;

import java.util.HashMap;
import java.util.Map;

/** The transform, and the offsets to commit for a batch. */
final class Confirmations {

    private Confirmations() {
    }

    /** key = parcel, value = the id of the scan being confirmed (so a duplicate is visible downstream). */
    static ProducerRecord<String, String> confirm(String output, ConsumerRecord<String, String> record) {
        var scan = ParcelScan.fromJson(record.value());
        return new ProducerRecord<>(output, scan.parcelId(), scan.eventId());
    }

    /** For each partition in the batch: the offset of the next record to read. */
    static Map<TopicPartition, OffsetAndMetadata> nextOffsets(ConsumerRecords<String, String> records) {
        var offsets = new HashMap<TopicPartition, OffsetAndMetadata>();
        for (var partition : records.partitions()) {
            var batch = records.records(partition);
            offsets.put(partition, new OffsetAndMetadata(batch.getLast().offset() + 1));
        }
        return offsets;
    }
}
