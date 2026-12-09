package com.engineeringwithspringboot.kafka.retries;

import org.apache.kafka.clients.producer.ProducerConfig;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * ❌ Retries on, idempotence off (switched off explicitly, or implicitly by an old client or a conflicting
 * setting). The broker cannot tell a retry from a new record, so a write whose reply was lost is stored
 * twice. With several requests in flight a retry can also land after a later batch: reordered.
 */
@Component("no-idempotence")
class NoIdempotence implements RetryPolicy {

    @Override
    public Map<String, Object> producerSettings() {
        return Map.of(
                ProducerConfig.ACKS_CONFIG, "all",
                ProducerConfig.ENABLE_IDEMPOTENCE_CONFIG, false,
                ProducerConfig.MAX_IN_FLIGHT_REQUESTS_PER_CONNECTION, 5);
    }
}
