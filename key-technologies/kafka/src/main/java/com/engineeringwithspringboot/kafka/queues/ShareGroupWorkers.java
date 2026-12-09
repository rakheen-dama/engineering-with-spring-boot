package com.engineeringwithspringboot.kafka.queues;

import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.AlterConfigOp;
import org.apache.kafka.clients.admin.ConfigEntry;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.AcknowledgeType;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.KafkaShareConsumer;
import org.apache.kafka.common.config.ConfigResource;
import org.apache.kafka.common.errors.TopicExistsException;
import org.apache.kafka.common.errors.WakeupException;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.*;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;

/**
 * Queues for Kafka (KIP-932, production-ready since 4.2): a share group. Records of a partition are handed
 * to any member, each under a time-limited lock, so all 6 workers share 3 partitions. Each record is
 * acknowledged on its own: ACCEPT when printed, RELEASE when it failed (delivered again). The broker counts
 * deliveries; after {@code share.delivery.count.limit} attempts it gives up on the record and, since 4.4,
 * copies it to the group's dead-letter topic. No ordering: that is the trade for sharing a partition.
 */
@Component("share-group")
class ShareGroupWorkers implements LabelWorkers {

    static final int DELIVERY_LIMIT = 3;

    private final Admin admin;
    private final String bootstrapServers;

    ShareGroupWorkers(Admin admin, @Value("${spring.kafka.bootstrap-servers}") String bootstrapServers) {
        this.admin = admin;
        this.bootstrapServers = bootstrapServers;
    }

    @Override
    public PrintCrew start(String topic, String group, int workers) throws Exception {
        String deadLetters = "dlq." + group;   // share-group DLQ names must start with "dlq."
        configureGroup(group, deadLetters);

        var printer = new LabelPrinter();
        var stopped = new CountDownLatch(workers);
        var consumers = new ArrayList<KafkaShareConsumer<String, String>>();
        for (int i = 0; i < workers; i++) {
            String worker = "worker-" + i;
            printer.register(worker);
            var consumer = new KafkaShareConsumer<String, String>(Map.of(
                    ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers,
                    ConsumerConfig.GROUP_ID_CONFIG, group,
                    ConsumerConfig.SHARE_ACKNOWLEDGEMENT_MODE_CONFIG, "explicit",
                    // Take at most 5 records at a time, so a busy worker does not hold work others could do.
                    ConsumerConfig.SHARE_ACQUIRE_MODE_CONFIG, "record_limit",
                    ConsumerConfig.MAX_POLL_RECORDS_CONFIG, 5),
                    new StringDeserializer(), new StringDeserializer());
            consumers.add(consumer);
            Thread.ofVirtual().name("share-" + worker).start(() -> work(worker, topic, consumer, printer, stopped));
        }
        return new PrintCrew() {
            @Override
            public LabelPrinter printer() {
                return printer;
            }

            @Override
            public Optional<String> deadLetterTopic() {
                return Optional.of(deadLetters);
            }

            @Override
            public void close() {
                consumers.forEach(KafkaShareConsumer::wakeup);
                try {
                    stopped.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
        };
    }

    private static void work(String worker, String topic, KafkaShareConsumer<String, String> consumer,
                             LabelPrinter printer, CountDownLatch stopped) {
        try (consumer) {
            consumer.subscribe(List.of(topic));
            while (true) {
                for (var record : consumer.poll(Duration.ofMillis(100))) {
                    try {
                        printer.print(worker, record.value());
                        consumer.acknowledge(record, AcknowledgeType.ACCEPT);
                    } catch (RuntimeException e) {
                        consumer.acknowledge(record, AcknowledgeType.RELEASE);   // try again; the broker counts
                    }
                }
                consumer.commitSync();
            }
        } catch (WakeupException | InterruptedException e) {
            // stopping
        } finally {
            stopped.countDown();
        }
    }

    /** Group settings live on the broker, per group: where to start, how many attempts, where failures go. */
    private void configureGroup(String group, String deadLetters) throws Exception {
        try {
            admin.createTopics(List.of(new NewTopic(deadLetters, 1, (short) 3)
                    .configs(Map.of("errors.deadletterqueue.group.enable", "true", "min.insync.replicas", "2")))).all().get();
        } catch (ExecutionException e) {
            if (!(e.getCause() instanceof TopicExistsException)) throw e;   // a crew for this group ran before
        }
        admin.incrementalAlterConfigs(Map.of(new ConfigResource(ConfigResource.Type.GROUP, group), List.of(
                set("share.auto.offset.reset", "earliest"),
                set("share.delivery.count.limit", String.valueOf(DELIVERY_LIMIT)),
                set("errors.deadletterqueue.topic.name", deadLetters),
                set("errors.deadletterqueue.copy.record.enable", "true")))).all().get();
    }

    private static AlterConfigOp set(String name, String value) {
        return new AlterConfigOp(new ConfigEntry(name, value), AlterConfigOp.OpType.SET);
    }
}
