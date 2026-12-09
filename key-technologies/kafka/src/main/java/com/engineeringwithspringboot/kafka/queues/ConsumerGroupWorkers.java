package com.engineeringwithspringboot.kafka.queues;

import com.engineeringwithspringboot.kafka.ConsumerLoop;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.IntStream;

/**
 * ❌ A consumer group used as a job queue. Each partition has exactly one owner, so with 3 partitions only
 * 3 of the 6 workers ever get a record; the others sit idle, and adding workers cannot make the queue go
 * faster. A record that fails can only be retried in place (blocking its partition) or skipped; here it
 * is logged and skipped, and nothing keeps it.
 */
@Component("consumer-group")
class ConsumerGroupWorkers implements LabelWorkers {

    private static final Logger log = LoggerFactory.getLogger(ConsumerGroupWorkers.class);

    private final String bootstrapServers;

    ConsumerGroupWorkers(@Value("${spring.kafka.bootstrap-servers}") String bootstrapServers) {
        this.bootstrapServers = bootstrapServers;
    }

    @Override
    public PrintCrew start(String topic, String group, int workers) {
        var printer = new LabelPrinter();
        var loops = IntStream.range(0, workers).mapToObj(i -> {
            String worker = "worker-" + i;
            printer.register(worker);
            return ConsumerLoop.start(bootstrapServers, group, List.of(topic), Map.of(), (consumer, records) -> {
                for (var record : records) {
                    try {
                        printer.print(worker, record.value());
                    } catch (RuntimeException e) {
                        log.warn("skipping record {}-{}@{}: {}", record.topic(), record.partition(), record.offset(), e.getMessage());
                    }
                }
                consumer.commitSync();
            });
        }).toList();
        return new PrintCrew() {
            @Override
            public LabelPrinter printer() {
                return printer;
            }

            @Override
            public Optional<String> deadLetterTopic() {
                return Optional.empty();
            }

            @Override
            public void close() {
                loops.forEach(ConsumerLoop::close);
            }
        };
    }
}
