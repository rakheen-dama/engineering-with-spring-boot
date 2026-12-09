package com.engineeringwithspringboot.kafka.commits;

import com.engineeringwithspringboot.kafka.parcels.ParcelScan;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Commits after applying (at-least-once) and makes the replay harmless: each scan's event id is recorded in
 * the same Postgres transaction as its effect, and a scan seen before is skipped. Kafka still delivers some
 * scans twice after a crash; Postgres applies each one once.
 */
@Component("idempotent-consumer")
class IdempotentConsumer implements ScanApplier {

    private final AppliedScans applied;
    private final TransactionTemplate tx;

    IdempotentConsumer(AppliedScans applied, TransactionTemplate tx) {
        this.applied = applied;
        this.tx = tx;
    }

    @Override
    public void handle(Consumer<String, String> consumer, ConsumerRecords<String, String> records) {
        String group = consumer.groupMetadata().groupId();
        for (var record : records) {
            var scan = ParcelScan.fromJson(record.value());
            tx.executeWithoutResult(status -> {
                if (applied.firstTime(group, scan)) applied.apply(record.topic(), scan);
            });
        }
        consumer.commitSync();
    }
}
