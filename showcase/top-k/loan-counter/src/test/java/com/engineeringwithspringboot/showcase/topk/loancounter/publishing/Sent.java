package com.engineeringwithspringboot.showcase.topk.loancounter.publishing;

import com.engineeringwithspringboot.showcase.topk.loancounter.support.Kafka;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.StringDeserializer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** A record of the topic with the snapshots. */
record Sent(String key, long revision, String text) {

    private static final JsonMapper JSON = new JsonMapper();

    JsonNode json() {
        return JSON.readTree(text);
    }

    Map<String, Long> titles() {
        var titles = new TreeMap<String, Long>();
        json().required("titles").forEach(title -> titles.put(title.required("titleId").asString(), title.required("loans").asLong()));
        return titles;
    }

    /** In the order in which they are listed. */
    List<String> order() {
        var order = new ArrayList<String>();
        json().required("titles").forEach(title -> order.add(title.required("titleId").asString() + " " + title.required("loans").asLong()));
        return order;
    }

    List<String> facts() {
        var facts = new ArrayList<String>();
        json().required("facts").forEach(fact -> facts.add(fact.required("key").asString() + ": " + fact.required("text").asString()));
        return facts;
    }

    /** All that the topic holds, in its order. */
    static List<Sent> all(String topic) {
        try (var consumer = new KafkaConsumer<>(Map.<String, Object>of("bootstrap.servers", Kafka.shared().address()),
                new StringDeserializer(), new StringDeserializer())) {
            var partition = new TopicPartition(topic, 0);
            consumer.assign(List.of(partition));
            consumer.seekToBeginning(List.of(partition));
            long end = consumer.endOffsets(List.of(partition)).get(partition);
            var all = new ArrayList<Sent>();
            for (long until = System.nanoTime() + 20_000_000_000L; consumer.position(partition) < end; ) {
                if (System.nanoTime() > until) {
                    throw new IllegalStateException("not all of " + topic + " could be read");
                }
                consumer.poll(Duration.ofMillis(100)).forEach(record -> all.add(new Sent(record.key(),
                        Long.parseLong(new String(record.headers().lastHeader("revision").value(), StandardCharsets.UTF_8)), record.value())));
            }
            return all;
        }
    }

    /** The newest record for each key, a tombstone too. */
    static Map<String, Sent> newest(String topic) {
        var newest = new TreeMap<String, Sent>();
        all(topic).forEach(sent -> newest.put(sent.key(), sent));
        return newest;
    }
}
