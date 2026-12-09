package com.engineeringwithspringboot.kafka.commits;

import com.engineeringwithspringboot.kafka.parcels.ParcelScan;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.springframework.stereotype.Component;

/**
 * ❌ Commits as soon as the batch arrives ("we have it now"), then applies it. If the process dies halfway,
 * Kafka already holds the offset past the whole batch: the rest of it is never read again. At-most-once.
 * Auto-commit does the same thing when records are handed to another thread before the next poll.
 */
@Component("commit-on-receive")
class CommitOnReceive implements ScanApplier {

    private final AppliedScans applied;

    CommitOnReceive(AppliedScans applied) {
        this.applied = applied;
    }

    @Override
    public void handle(Consumer<String, String> consumer, ConsumerRecords<String, String> records) {
        consumer.commitSync();
        for (var record : records) {
            applied.apply(record.topic(), ParcelScan.fromJson(record.value()));
        }
    }
}
