package com.engineeringwithspringboot.showcase.strava.leaderboard.web;

import io.micrometer.observation.ObservationPredicate;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.server.observation.ServerRequestObservationContext;

/** Keeps traces to work someone asked for: else every run of a job and every health probe starts an empty one of its own. */
@Configuration(proxyBeanMethods = false)
class Observations {

    @Bean
    ObservationPredicate quietObservations() {
        return (name, context) -> !name.equals("tasks.scheduled.execution")
                && !(context instanceof ServerRequestObservationContext server
                        && server.getCarrier().getRequestURI().startsWith("/actuator"));
    }
}
