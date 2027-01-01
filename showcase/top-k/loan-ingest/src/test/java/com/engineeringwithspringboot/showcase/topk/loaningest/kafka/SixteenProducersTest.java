package com.engineeringwithspringboot.showcase.topk.loaningest.kafka;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.topk.loaningest.support.App;
import com.engineeringwithspringboot.showcase.topk.loaningest.support.App.Reply;
import com.engineeringwithspringboot.showcase.topk.loaningest.support.Kafka;
import com.engineeringwithspringboot.showcase.topk.loaningest.support.Passes;
import com.engineeringwithspringboot.showcase.topk.loaningest.support.Together;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.Test;

/** The sixteen against a real Kafka: their names, their predecessors, and more desks than producers (gaps 6 and 14). */
class SixteenProducersTest {

    private static final AtomicInteger INSTANCES = new AtomicInteger(500);

    private final int instance = INSTANCES.incrementAndGet();
    private final String topic = "loans." + UUID.randomUUID();
    private final Kafka kafka = Kafka.shared();

    private final List<String> sixteen = IntStream.range(0, 16).mapToObj(n -> "loan-ingest-" + instance + "-" + n).toList();

    /** Ready means that the first request pays for nothing. */
    @Test
    void allOpenBeforeItIsReadyAndNeverAnyOther() {
        try (var app = app()) {
            assertThat(kafka.names("loan-ingest-" + instance + "-")).containsExactlyInAnyOrderElementsOf(sixteen);
            var replies = Together.run(100, n -> app.handIn("desk-01", "k-" + n, App.titles(3)));
            assertThat(replies).extracting(Reply::status).isSubsetOf(202, 503);
            assertThat(kafka.names("loan-ingest-" + instance + "-")).containsExactlyInAnyOrderElementsOf(sixteen);
            assertThat(app.manage("/actuator/prometheus").body()).containsPattern("ingest_producers_open(\\{[^}]*})? 16");
        }
    }

    /**
     * A predecessor was killed in the middle of transactions, one with each name. They would stay open for a minute (their own
     * limit), and nobody could read past them.
     */
    @Test
    void whatAPredecessorLeftOpenIsEndedAtTheStart() throws Exception {
        try (var first = app()) {
            assertThat(first.handIn("desk-01", "before", App.titles(8)).status()).isEqualTo(202);
        }
        for (var name : sixteen) {
            leaveOpen(name);
        }
        long began = System.nanoTime();
        try (var successor = app()) {
            assertThat(successor.handIn("desk-01", "after", App.titles(8)).status()).isEqualTo(202);
            var keys = kafka.committed(topic).stream().map(r -> r.value().startsWith("{") ? Kafka.header(r, "request-key").split(":")[1] : "half")
                    .collect(Collectors.toSet());
            assertThat(keys).containsExactlyInAnyOrder("before", "after");
        }
        assertThat(System.nanoTime() - began).as("long before their own limit").isLessThan(TimeUnit.SECONDS.toNanos(30));
    }

    /** 50 connections, 1,000 requests of 20 loans. Whoever is told to try again does. */
    @Test
    void aBurst() {
        try (var app = app()) {
            var body = App.loans(App.titles(20));
            var next = new AtomicInteger();
            var codes = new ConcurrentHashMap<String, Integer>();
            Together.run(50, connection -> {
                for (int n; (n = next.getAndIncrement()) < 1_000; ) {
                    Reply reply;
                    while ((reply = app.post(Passes.of("desk-01"), "burst-" + n, body)).status() != 202) {
                        codes.merge(reply.code(), 1, Integer::sum);
                    }
                }
                return null;
            });
            assertThat(codes.keySet()).as("%s", codes).isSubsetOf("busy");
            var copies = kafka.committed(topic).stream().collect(Collectors.groupingBy(r -> Kafka.header(r, "request-key")));
            assertThat(copies).hasSize(1_000);
            assertThat(copies.values()).allSatisfy(records -> assertThat(records).as("each once, whole").hasSize(20));
        }
    }

    private App app() {
        return new App("KAFKA_BOOTSTRAP_SERVERS=" + kafka.address(), "INGEST_INSTANCE=" + instance, "ingest.topics.loans=" + topic).awaitReady();
    }

    /** As one that is killed leaves it: written, neither committed nor taken back, and its sockets just gone. */
    private void leaveOpen(String name) throws Exception {
        var killed = new KafkaProducer<>(Map.<String, Object>of("bootstrap.servers", kafka.address(), "transactional.id", name,
                "transaction.timeout.ms", "60000"), new StringSerializer(), new StringSerializer());
        killed.initTransactions();
        killed.beginTransaction();
        for (int partition = 0; partition < 4; partition++) {
            killed.send(new ProducerRecord<>(topic, partition, "half", "half")).get(10, TimeUnit.SECONDS);
        }
        killed.close(Duration.ZERO);
    }
}
