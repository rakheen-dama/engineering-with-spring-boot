package com.engineeringwithspringboot.kafka;

import org.apache.kafka.clients.consumer.*;
import org.apache.kafka.common.errors.WakeupException;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CountDownLatch;

/**
 * A plain {@link KafkaConsumer} poll loop on its own thread: poll, hand the batch to a handler, repeat.
 * The handler decides when to commit. If the handler throws, the loop "crashes": the consumer is closed
 * without committing anything, as if the process had died.
 */
public final class ConsumerLoop implements AutoCloseable {

    @FunctionalInterface
    public interface BatchHandler {
        void handle(Consumer<String, String> consumer, ConsumerRecords<String, String> records) throws Exception;
    }

    private static final Logger log = LoggerFactory.getLogger(ConsumerLoop.class);

    private final KafkaConsumer<String, String> consumer;
    private final CountDownLatch stopped = new CountDownLatch(1);
    private volatile boolean running = true;
    private volatile Throwable crash;

    private ConsumerLoop(KafkaConsumer<String, String> consumer) {
        this.consumer = consumer;
    }

    public static ConsumerLoop start(String bootstrapServers, String groupId, Collection<String> topics,
                                     Map<String, Object> overrides, BatchHandler handler) {
        var props = new HashMap<String, Object>();
        props.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers);
        props.put(ConsumerConfig.GROUP_ID_CONFIG, groupId);
        props.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        props.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        props.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        props.put(ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, false);
        props.putAll(overrides);
        var loop = new ConsumerLoop(new KafkaConsumer<>(props));
        Thread.ofVirtual().name("consumer-" + groupId).start(() -> loop.run(topics, handler));
        return loop;
    }

    private void run(Collection<String> topics, BatchHandler handler) {
        try {
            consumer.subscribe(topics);
            while (running) {
                var records = consumer.poll(Duration.ofMillis(100));
                if (!records.isEmpty()) handler.handle(consumer, records);
            }
        } catch (WakeupException e) {
            // close() was called
        } catch (Throwable t) {
            crash = t;
            log.info("consumer loop crashed: {}", t.getMessage());
        } finally {
            consumer.close(CloseOptions.timeout(Duration.ZERO));
            stopped.countDown();
        }
    }

    /** True once the handler has thrown and the consumer is gone. */
    public boolean crashed() {
        return crash != null && stopped.getCount() == 0;
    }

    @Override
    public void close() {
        running = false;
        consumer.wakeup();
        try {
            stopped.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
