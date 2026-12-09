package com.engineeringwithspringboot.kafka.batching;

import org.apache.kafka.clients.producer.Producer;

/** Reads the producer's own counters. */
final class ProducerMetrics {

    private ProducerMetrics() {
    }

    /** Requests sent to the brokers (per-broker "request-total"): produce requests plus a handful of metadata calls. */
    static long requests(Producer<?, ?> producer) {
        return producer.metrics().entrySet().stream()
                .filter(e -> e.getKey().group().equals("producer-node-metrics") && e.getKey().name().equals("request-total"))
                .filter(e -> !e.getKey().tags().getOrDefault("node-id", "").startsWith("node--"))   // bootstrap connections
                .mapToLong(e -> ((Number) e.getValue().metricValue()).longValue())
                .sum();
    }
}
