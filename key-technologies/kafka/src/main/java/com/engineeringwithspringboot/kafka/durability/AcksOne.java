package com.engineeringwithspringboot.kafka.durability;

import org.apache.kafka.clients.producer.ProducerConfig;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * ❌ {@code acks=1}: the leader answers as soon as the record is in its own log, before any follower has
 * copied it. If the leader dies in that window, a follower that never had the record becomes leader, and
 * the record is gone although the producer was told it was stored. (Idempotence needs acks=all, so it
 * has to be switched off too. Kafka clients default to acks=all since 3.0; this is a deliberate downgrade
 * "for speed".)
 */
@Component("acks-1")
class AcksOne implements DurabilityPolicy {

    @Override
    public Map<String, Object> producerSettings() {
        return Map.of(
                ProducerConfig.ACKS_CONFIG, "1",
                ProducerConfig.ENABLE_IDEMPOTENCE_CONFIG, false);
    }
}
