package com.engineeringwithspringboot.showcase.topk.loancounter.support;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.header.Header;
import org.apache.kafka.common.header.internals.RecordHeader;
import org.apache.kafka.common.serialization.StringSerializer;

/**
 * Hands loans in as loan-ingest does: a request is a transaction with a record per loan (contracts/events.md). It keeps its own
 * list of what was answered with 202, and when.
 */
public final class Desks implements AutoCloseable {

    private static final DateTimeFormatter MILLIS = DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC);
    private static final AtomicInteger NUMBER = new AtomicInteger();

    /** Loans of titles, the same ones whenever it is sent. {@code acceptedAt}: when its first 202 was given; null before. */
    public static final class Request {
        public final String key;
        public final List<String> titles;
        private final String loanedAt;
        private volatile Instant acceptedAt;

        private Request(String key, List<String> titles, String loanedAt) {
            this.key = key;
            this.titles = titles;
            this.loanedAt = loanedAt;
        }

        public Instant acceptedAt() {
            return acceptedAt;
        }
    }

    private final String kafka;
    private final String topic;
    private final String name = "desk-" + NUMBER.incrementAndGet();
    private final Map<Long, KafkaProducer<String, String>> producers = new ConcurrentHashMap<>();
    private final AtomicInteger requests = new AtomicInteger();
    private final List<Request> accepted = java.util.Collections.synchronizedList(new ArrayList<>());

    public Desks(Kafka kafka, String topic) {
        this.kafka = kafka.address();
        this.topic = topic;
    }

    /** A thread has a producer of its own. */
    public KafkaProducer<String, String> producer() {
        return producers.computeIfAbsent(Thread.currentThread().threadId(), thread -> {
            var producer = new KafkaProducer<>(Map.<String, Object>of("bootstrap.servers", kafka, "transactional.id", topic + "-" + name + "-" + thread,
                    "transaction.timeout.ms", 10_000, "max.block.ms", 20_000, "metadata.max.age.ms", 1_000, "linger.ms", 0),
                    new StringSerializer(), new StringSerializer());
            producer.initTransactions();
            return producer;
        });
    }

    public Request request(String... titles) {
        return requestAt(Instant.now(), titles);
    }

    public Request requestAt(Instant loanedAt, String... titles) {
        return requestAt(MILLIS.format(loanedAt), titles);
    }

    public Request requestAt(String loanedAt, String... titles) {
        return new Request(name + ":" + requests.incrementAndGet() + ":" + "0".repeat(32), List.of(titles), loanedAt);
    }

    /** Hands it in, and answers it with 202. */
    public Request handIn(Request request) {
        var producer = producer();
        producer.beginTransaction();
        send(producer, request);
        producer.commitTransaction();
        accept(request);
        return request;
    }

    public Request handIn(String... titles) {
        return handIn(request(titles));
    }

    /** One copy of it, in a transaction that the caller has begun and will end. */
    public void send(KafkaProducer<String, String> producer, Request request) {
        var copy = UUID.randomUUID().toString();
        var receivedAt = MILLIS.format(Instant.now());
        boolean first = true;
        for (var title : request.titles) {
            var headers = new ArrayList<Header>(List.of(header("request-key", request.key), header("copy", copy)));
            if (first) {
                headers.add(header("first", "1"));
            }
            first = false;
            producer.send(new ProducerRecord<>(topic, null, title, "{\"titleId\":\"" + title + "\",\"loanedAt\":\"" + request.loanedAt
                    + "\",\"receivedAt\":\"" + receivedAt + "\"}", headers));
        }
    }

    /** The commit has returned: from now on it must count. */
    public void accept(Request request) {
        synchronized (request) {
            if (request.acceptedAt == null) {
                request.acceptedAt = Instant.now().truncatedTo(ChronoUnit.MILLIS);
                accepted.add(request);
            }
        }
    }

    private static Header header(String name, String text) {
        return new RecordHeader(name, text.getBytes(StandardCharsets.UTF_8));
    }

    public List<Request> accepted() {
        synchronized (accepted) {
            return List.copyOf(accepted);
        }
    }

    /** What has to be counted, title by title. */
    public Map<String, Long> truth() {
        var truth = new HashMap<String, Long>();
        accepted().forEach(request -> request.titles.forEach(title -> truth.merge(title, 1L, Long::sum)));
        return truth;
    }

    @Override
    public void close() {
        producers.values().forEach(producer -> producer.close(java.time.Duration.ZERO));
    }
}
