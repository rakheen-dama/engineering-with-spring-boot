package com.engineeringwithspringboot.kafka.exactlyonce;

import com.engineeringwithspringboot.kafka.ConsumerLoop;
import org.apache.kafka.clients.producer.Producer;

import java.time.Duration;

/**
 * One running instance of a processor: its consumer loop and its producer. If the loop crashes, the
 * producer is left as it was (a crashed process does not clean up); {@link #close()} discards both.
 */
public record ProcessorInstance(ConsumerLoop loop, Producer<String, String> producer) implements AutoCloseable {

    public boolean crashed() {
        return loop.crashed();
    }

    @Override
    public void close() {
        loop.close();
        producer.close(Duration.ZERO);
    }
}
