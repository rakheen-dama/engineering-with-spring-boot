package com.engineeringwithspringboot.uber.location;

import com.engineeringwithspringboot.uber.location.LocationProperties.Availability;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.stereotype.Component;
import org.springframework.util.backoff.FixedBackOff;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * Episode 8: a copy of who is on a ride, from ride-service's events, so that a search returns drivers who can say yes.
 * The copy is a little behind. That is allowed: an offer to somebody who has just got a ride is refused by
 * ride-service, and only costs the next search.
 */
@Component
class DriverEvents {

    record DriverState(String driverId, boolean busy, long version) {
    }

    private final LocationStore store;
    private final LocationProperties properties;
    private final JsonMapper json;

    DriverEvents(LocationStore store, LocationProperties properties, JsonMapper json) {
        this.store = store;
        this.properties = properties;
        this.json = json;
    }

    @KafkaListener(id = "drivers", topics = "${location.topics.drivers}", groupId = "${location.group}")
    void onDriver(String event) {
        if (properties.availability() == Availability.EVENTS) {
            var driver = json.readValue(event, DriverState.class);
            store.busy(driver.driverId(), driver.busy(), driver.version());
        }
    }

    @Configuration
    static class Consumer {

        /** An event that can't be applied now is tried until it can: skipped, a driver would stay "on a ride". */
        @Bean
        DefaultErrorHandler retryUntilApplied() {
            var handler = new DefaultErrorHandler(new FixedBackOff(1_000, FixedBackOff.UNLIMITED_ATTEMPTS));
            handler.addNotRetryableExceptions(JacksonException.class);
            return handler;
        }

        /** ride-service's topic, declared here too with the same settings: whoever starts first creates it. */
        @Bean
        NewTopic driversTopic(LocationProperties properties) {
            return TopicBuilder.name(properties.topics().drivers()).partitions(properties.topics().partitions())
                    .replicas(1).build();
        }
    }
}
