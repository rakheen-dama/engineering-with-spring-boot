package com.engineeringwithspringboot.showcase.strava.activity.web;

import io.micrometer.observation.ObservationPredicate;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.server.observation.ServerRequestObservationContext;

/**
 * Keeps traces to work someone asked for. Without this, every run of a scheduled task and every health probe starts its own
 * empty trace, and in Jaeger they bury the requests.
 */
@Configuration(proxyBeanMethods = false)
class Observations {

    @Bean
    ObservationPredicate quietObservations() {
        return (name, context) -> !name.equals("tasks.scheduled.execution")
                && !(context instanceof ServerRequestObservationContext server
                        && server.getCarrier().getRequestURI().startsWith("/actuator"));
    }
}
