package com.engineeringwithspringboot.showcase.scalingreads.visitors;

import io.micrometer.observation.ObservationPredicate;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.server.observation.ServerRequestObservationContext;

/** Keeps traces to work someone asked for: no empty traces for health probes. */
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
