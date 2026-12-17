package com.engineeringwithspringboot.topk.ingest;

import io.micrometer.observation.ObservationRegistry;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.core.ProducerFactory;
import tools.jackson.databind.json.JsonMapper;

/** Episode 11's option ({@code ingest.requests}). */
@Configuration
class Senders {

    @Bean
    ViewSender viewSender(IngestProperties properties, KafkaTemplate<String, String> kafka,
                          ProducerFactory<String, String> bootProducers, JsonMapper json,
                          ObjectProvider<SendHooks> hooks, ObjectProvider<ObservationRegistry> observations) {
        var seams = hooks.orderedStream().toList();
        return switch (properties.requests()) {
            case INDEPENDENT -> new IndependentSends(kafka, json, properties, seams);
            // Boot's producer configuration (spring.kafka.producer.*), in a factory of its own with transactions.
            case TRANSACTIONAL -> new TransactionalSends(bootProducers.getConfigurationProperties(), json,
                    properties, seams, observations.getIfUnique(() -> ObservationRegistry.NOOP));
        };
    }
}
