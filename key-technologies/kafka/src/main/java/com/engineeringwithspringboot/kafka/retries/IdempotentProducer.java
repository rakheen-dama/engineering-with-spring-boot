package com.engineeringwithspringboot.kafka.retries;

import org.apache.kafka.clients.producer.ProducerConfig;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * Idempotent producer (the default since Kafka 3.0): the broker gives the producer an id, and every batch
 * carries that id and a sequence number per partition. A batch whose sequence the broker has already
 * written is acknowledged again instead of being appended again, and batches are kept in order.
 * It protects against the producer's own retries only, not against the application calling send() twice.
 */
@Component("idempotent-producer")
class IdempotentProducer implements RetryPolicy {

    @Override
    public Map<String, Object> producerSettings() {
        return Map.of(
                ProducerConfig.ACKS_CONFIG, "all",
                ProducerConfig.ENABLE_IDEMPOTENCE_CONFIG, true,
                ProducerConfig.MAX_IN_FLIGHT_REQUESTS_PER_CONNECTION, 5);
    }
}
