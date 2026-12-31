package com.engineeringwithspringboot.showcase.topk.loaningest.web;

import io.micrometer.observation.ObservationPredicate;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.server.observation.ServerRequestObservationContext;

/** Keeps traces to what desks asked for: else every look at Kafka and every health probe starts an empty one of its own. */
@Configuration(proxyBeanMethods = false)
class Observations {

    @Bean
    ObservationPredicate quietObservations() {
        return (name, context) -> !name.equals("tasks.scheduled.execution")
                && !(context instanceof ServerRequestObservationContext server
                        && server.getCarrier().getRequestURI().startsWith("/actuator"));
    }
}
