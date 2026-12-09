package com.engineeringwithspringboot.kafka.durability;

import org.apache.kafka.clients.producer.ProducerConfig;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * {@code acks=all}: the leader answers once every replica in the in-sync set (ISR) has the record, and
 * refuses the write if fewer than {@code min.insync.replicas} (2) are in sync. Any replica that can become
 * leader has every acknowledged record. The price: latency of a follower round trip, and writes are
 * refused while only one replica is in sync.
 */
@Component("acks-all")
class AcksAll implements DurabilityPolicy {

    @Override
    public Map<String, Object> producerSettings() {
        return Map.of(
                ProducerConfig.ACKS_CONFIG, "all",
                ProducerConfig.ENABLE_IDEMPOTENCE_CONFIG, true);
    }
}
