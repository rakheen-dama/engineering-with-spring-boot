package com.engineeringwithspringboot.showcase.topk.loancounter.publishing;

import com.engineeringwithspringboot.showcase.topk.loancounter.CounterProperties;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.springframework.kafka.KafkaException;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.core.JsonGenerator;
import tools.jackson.databind.SerializationContext;
import tools.jackson.databind.ValueSerializer;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.module.SimpleModule;

/** The topic {@code top-titles.snapshots}: one publication's records, in order (contracts/events.md). */
@Component
class Snapshots {

    static final Duration PATIENCE = Duration.ofSeconds(1);

    private static final JsonMapper JSON = JsonMapper.builder().addModule(new SimpleModule().addSerializer(Instant.class, new Milliseconds()))
            .build();

    /** @param value null: a tombstone */
    record Message(String key, Object value) {
    }

    /** @param problem why not all of them were; null if they were */
    record Answer(Set<String> taken, Exception problem) {
    }

    private record Sent(String key, CompletableFuture<?> answer) {
    }

    /** Times always have three digits of milliseconds, also {@code .000}. */
    private static final class Milliseconds extends ValueSerializer<Instant> {

        private static final DateTimeFormatter FORMAT = DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC);

        @Override
        public void serialize(Instant time, JsonGenerator json, SerializationContext context) {
            json.writeString(FORMAT.format(time));
        }
    }

    private final KafkaTemplate<String, String> kafka;
    private final String topic;

    Snapshots(KafkaTemplate<String, String> kafka, CounterProperties properties) {
        this.kafka = kafka;
        this.topic = properties.topics().snapshots();
    }

    /**
     * Sends them and waits, 1 s in all (gap 11); a send that has begun by then can take the producer's own second more. What wasn't
     * taken in time may still arrive: every record is right by itself.
     */
    Answer send(long revision, List<Message> messages) {
        long until = System.nanoTime() + PATIENCE.toNanos();
        var sent = new ArrayList<Sent>();
        Exception problem = null;
        try {
            for (var message : messages) {
                if (System.nanoTime() - until >= 0) {
                    throw new TimeoutException("only " + sent.size() + " of " + messages.size() + " records were sent within " + PATIENCE);
                }
                sent.add(new Sent(message.key(), kafka.send(record(revision, message))));
            }
        } catch (KafkaException | TimeoutException e) {
            problem = e;
        }
        try {
            CompletableFuture.allOf(sent.stream().map(Sent::answer).toArray(CompletableFuture[]::new))
                    .get(Math.max(0, until - System.nanoTime()), TimeUnit.NANOSECONDS);
        } catch (ExecutionException | TimeoutException e) {
            problem = problem == null ? e : problem;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            problem = e;
        }
        var taken = new HashSet<String>();
        sent.stream().filter(one -> one.answer().state() == Future.State.SUCCESS).forEach(one -> taken.add(one.key()));
        return new Answer(taken, problem);
    }

    /** The next one is sent by a new producer. */
    void forget() {
        kafka.getProducerFactory().reset();
    }

    private ProducerRecord<String, String> record(long revision, Message message) {
        var record = new ProducerRecord<>(topic, message.key(), message.value() == null ? null : JSON.writeValueAsString(message.value()));
        record.headers().add("revision", Long.toString(revision).getBytes(StandardCharsets.US_ASCII));
        return record;
    }
}
