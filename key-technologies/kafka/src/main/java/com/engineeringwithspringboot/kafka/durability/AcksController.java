package com.engineeringwithspringboot.kafka.durability;

import com.engineeringwithspringboot.kafka.Producers;
import com.engineeringwithspringboot.kafka.parcels.ParcelScan;
import com.engineeringwithspringboot.kafka.parcels.Status;
import jakarta.annotation.PreDestroy;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import static com.engineeringwithspringboot.kafka.web.Strategies.pick;

/** Episode 4 over HTTP: one producer per durability policy, writing to {@code parcel-scans}. */
@RestController
class AcksController {

    record Stored(int partition, long offset) {
    }

    private final Map<String, DurabilityPolicy> strategies;
    private final String bootstrapServers;
    private final Map<String, KafkaProducer<String, String>> producers = new ConcurrentHashMap<>();

    AcksController(Map<String, DurabilityPolicy> strategies, @Value("${spring.kafka.bootstrap-servers}") String bootstrapServers) {
        this.strategies = strategies;
        this.bootstrapServers = bootstrapServers;
    }

    @PostMapping("/acks/scans")
    Stored scan(@RequestParam String strategy, @RequestParam String parcelId) throws Exception {
        var policy = pick(strategies, strategy);
        var producer = producers.computeIfAbsent(strategy, s -> Producers.create(bootstrapServers, policy.producerSettings()));
        var scan = ParcelScan.of(parcelId, "shop-1", Status.IN_TRANSIT);
        var meta = producer.send(new ProducerRecord<>("parcel-scans", parcelId, scan.toJson())).get();
        return new Stored(meta.partition(), meta.offset());
    }

    @PreDestroy
    void close() {
        producers.values().forEach(KafkaProducer::close);
    }
}
