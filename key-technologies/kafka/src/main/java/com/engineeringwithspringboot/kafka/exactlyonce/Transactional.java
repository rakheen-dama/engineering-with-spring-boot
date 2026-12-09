package com.engineeringwithspringboot.kafka.exactlyonce;

import com.engineeringwithspringboot.kafka.ConsumerLoop;
import com.engineeringwithspringboot.kafka.Producers;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;
import java.util.Map;

/**
 * Kafka transactions (KIP-98, KIP-447). The confirmations and the input offsets are written in one
 * transaction: {@code sendOffsetsToTransaction} makes the offset commit part of it. Either both become
 * visible or neither does. A crash leaves the transaction open; when the instance restarts with the same
 * {@code transactional.id}, {@code initTransactions()} aborts it and fences the old producer, so a "zombie"
 * that wakes up later cannot commit. Readers must use {@code isolation.level=read_committed}; records of an
 * aborted transaction stay in the log, and {@code read_uncommitted} readers still see them.
 */
@Component("transactional")
class Transactional implements ConfirmationProcessor {

    private final String bootstrapServers;
    private final ObjectProvider<CommitHook> hook;

    Transactional(@Value("${spring.kafka.bootstrap-servers}") String bootstrapServers, ObjectProvider<CommitHook> hook) {
        this.bootstrapServers = bootstrapServers;
        this.hook = hook;
    }

    @Override
    public ProcessorInstance start(String input, String output, String group, String instanceId) {
        var producer = Producers.create(bootstrapServers, Map.of(
                ProducerConfig.TRANSACTIONAL_ID_CONFIG, "confirmations-" + instanceId));
        try {
            producer.initTransactions();   // aborts what a previous incarnation left open, and fences it
        } catch (RuntimeException e) {
            producer.close(Duration.ZERO);
            throw e;
        }
        var loop = ConsumerLoop.start(bootstrapServers, group, List.of(input),
                Map.of(ConsumerConfig.ISOLATION_LEVEL_CONFIG, "read_committed"),
                (consumer, records) -> {
                    producer.beginTransaction();
                    for (var record : records) {
                        producer.send(Confirmations.confirm(output, record));
                    }
                    hook.ifAvailable(CommitHook::beforeCommit);   // <- a crash here: nothing is committed
                    producer.sendOffsetsToTransaction(Confirmations.nextOffsets(records), consumer.groupMetadata());
                    producer.commitTransaction();
                });
        return new ProcessorInstance(loop, producer);
    }
}
