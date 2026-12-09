package com.engineeringwithspringboot.kafka.exactlyonce;

import com.engineeringwithspringboot.kafka.ConsumerLoop;
import com.engineeringwithspringboot.kafka.Producers;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.RecordMetadata;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Future;

/**
 * ❌ Sends the batch's confirmations (idempotent producer, acks=all), waits for them, then commits the input
 * offsets. Each step is safe; together they are not atomic. If the process dies between them, the batch is
 * read again after the restart and its confirmations are written again: the idempotent producer only
 * deduplicates its own retries, and the restarted process is a new producer.
 */
@Component("at-least-once")
class AtLeastOnce implements ConfirmationProcessor {

    private final String bootstrapServers;
    private final ObjectProvider<CommitHook> hook;

    AtLeastOnce(@Value("${spring.kafka.bootstrap-servers}") String bootstrapServers, ObjectProvider<CommitHook> hook) {
        this.bootstrapServers = bootstrapServers;
        this.hook = hook;
    }

    @Override
    public ProcessorInstance start(String input, String output, String group, String instanceId) {
        var producer = Producers.create(bootstrapServers, Map.of(ProducerConfig.ENABLE_IDEMPOTENCE_CONFIG, true));
        var loop = ConsumerLoop.start(bootstrapServers, group, List.of(input), Map.of(), (consumer, records) -> {
            var sent = new ArrayList<Future<RecordMetadata>>();
            for (var record : records) {
                sent.add(producer.send(Confirmations.confirm(output, record)));
            }
            producer.flush();
            for (var send : sent) send.get();                   // every confirmation is stored and acknowledged
            hook.ifAvailable(CommitHook::beforeCommit);         // <- a crash here
            consumer.commitSync(Confirmations.nextOffsets(records));
        });
        return new ProcessorInstance(loop, producer);
    }
}
