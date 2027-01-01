package com.engineeringwithspringboot.showcase.topk.toptitles.support;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.header.internals.RecordHeader;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/** Plays loan-counter: publishes what contracts/events.md says, made from the contracts' examples, on a topic of its own. */
public final class Counter {

    public static final List<String> WINDOWS = List.of("last-60-minutes", "today", "this-month", "ever");
    /** The day sheet that the example's list names. */
    public static final String DAY = "2026-12-29";

    public final String topic;
    private final Kafka kafka;

    public Counter(Kafka kafka) {
        this.kafka = kafka;
        this.topic = "snapshots-" + UUID.randomUUID();
    }

    /** With its topic declared. */
    public static Counter ready() {
        var counter = new Counter(Kafka.shared());
        counter.kafka.declare(counter.topic);
        return counter;
    }

    public String[] and(Redis redis) {
        return and(redis.port());
    }

    /** An app's settings: this topic, and Redis on that port. */
    public String[] and(int redisPort) {
        return new String[] {"KAFKA_BOOTSTRAP_SERVERS=" + kafka.address(), "titles.snapshots-topic=" + topic, "REDIS_PORT=" + redisPort};
    }

    /** A whole publication, in the contract's order: a changed sheet, the boards, the list, the operator's figures. */
    public void publish(long revision) {
        send(publication(revision));
    }

    public void send(List<ProducerRecord<String, String>> records) {
        kafka.send(records);
    }

    public List<ProducerRecord<String, String>> publication(long revision) {
        var records = new ArrayList<ProducerRecord<String, String>>();
        records.add(record("sheet:day:" + DAY, revision, sheet(revision)));
        for (var window : WINDOWS) {
            records.add(record("board:" + window, revision, board(window, revision)));
        }
        records.add(record("sheets", revision, list(revision, revision)));
        records.add(record("counting", revision, example("counting-record", revision)));
        return records;
    }

    public ProducerRecord<String, String> record(String key, long revision, JsonNode value) {
        return record(key, Long.toString(revision), value == null ? null : value.toString());
    }

    public ProducerRecord<String, String> record(String key, String revision, String value) {
        return new ProducerRecord<>(topic, null, key, value,
                List.of(new RecordHeader("revision", revision.getBytes(StandardCharsets.UTF_8))));
    }

    /** All loans together are as many as the revision: so nobody can mix two of them up. */
    public static ObjectNode board(String window, long revision) {
        var board = example(window.equals("ever") ? "board-ever-record" : "board-record", revision);
        return board.put("window", window).put("loans", revision);
    }

    public static ObjectNode sheet(long revision) {
        return example("sheet-record", revision);
    }

    /** The example's list, but it names this revision of the day sheet {@link #DAY}. */
    public static ObjectNode list(long revision, long ofTheDay) {
        var list = example("sheets-record", revision);
        list.required("sheets").forEach(sheet -> {
            if (sheet.required("id").asString().equals(DAY)) {
                ((ObjectNode) sheet).put("revision", ofTheDay);
            }
        });
        return list;
    }

    public static ObjectNode example(String name, long revision) {
        return ((ObjectNode) Api.JSON.readTree(Contract.example(name))).put("revision", revision);
    }

    /** Instead of its titles: {@code n} others, the first with n loans, the last with 1; then these. */
    public static ObjectNode withTitles(ObjectNode snapshot, int n, String... others) {
        var titles = snapshot.putArray("titles");
        IntStream.range(0, n).forEach(i -> titles.addObject().put("titleId", "other-" + i).put("loans", 10_000 + n - i));
        for (int i = 0; i < others.length; i += 2) {
            titles.addObject().put("titleId", others[i]).put("loans", Long.parseLong(others[i + 1]));
        }
        return snapshot;
    }

    public static ObjectNode at(ObjectNode snapshot, Instant computedAt, Instant countedUpTo) {
        return snapshot.put("computedAt", computedAt.toString()).put("countedUpTo", countedUpTo.toString());
    }
}
