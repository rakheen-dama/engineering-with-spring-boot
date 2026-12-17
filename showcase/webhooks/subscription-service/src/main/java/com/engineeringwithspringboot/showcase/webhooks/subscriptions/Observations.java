package com.engineeringwithspringboot.showcase.webhooks.subscriptions;

import io.micrometer.observation.ObservationPredicate;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.server.observation.ServerRequestObservationContext;

/**
 * Keeps traces to work someone asked for. Without this, every run of a scheduled task (the outbox relay polls every
 * 100 ms) and every health probe starts its own empty trace, and in Jaeger they bury the requests. Work that a
 * scheduled task does for a request still gets its span: the relay continues the trace stored with each row.
 */
@Configuration(proxyBeanMethods = false)
class Observations {

    @Bean
    ObservationPredicate quietObservations() {
        return (name, context) -> {
            if (name.equals("tasks.scheduled.execution")) {
                return false;
            }
            if (context instanceof ServerRequestObservationContext server) {
                return !server.getCarrier().getRequestURI().startsWith("/actuator");
            }
            return true;
        };
    }
}
