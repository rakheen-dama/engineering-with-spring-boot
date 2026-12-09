package com.engineeringwithspringboot.kafka.commits;

import com.engineeringwithspringboot.kafka.parcels.ParcelScan;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.springframework.stereotype.Component;

/**
 * ❌ Applies the batch, then commits. Nothing is lost: after a crash the batch is read again. But the
 * scans applied before the crash are applied a second time. At-least-once: right for Kafka, wrong for a
 * side effect that is not safe to repeat.
 */
@Component("commit-after")
class CommitAfter implements ScanApplier {

    private final AppliedScans applied;

    CommitAfter(AppliedScans applied) {
        this.applied = applied;
    }

    @Override
    public void handle(Consumer<String, String> consumer, ConsumerRecords<String, String> records) {
        for (var record : records) {
            applied.apply(record.topic(), ParcelScan.fromJson(record.value()));
        }
        consumer.commitSync();
    }
}
