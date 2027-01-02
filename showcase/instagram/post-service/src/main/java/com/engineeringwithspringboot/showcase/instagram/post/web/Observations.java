package com.engineeringwithspringboot.showcase.instagram.post.web;

import io.micrometer.observation.ObservationPredicate;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.server.observation.ServerRequestObservationContext;

/** Keeps traces to work someone asked for: else every run of a job and every health probe starts an empty one of its own. */
@Configuration(proxyBeanMethods = false)
class Observations {

    @Bean
    ObservationPredicate quietObservations() {
        return (name, context) -> {
            if (name.equals("tasks.scheduled.execution")) {
                return false;
            }
            if (context instanceof ServerRequestObservationContext server) {
                var path = server.getCarrier().getRequestURI();
                return !path.startsWith("/actuator") && !path.equals("/internal/drafts/waiting");       // asked every 30 s
            }
            return true;
        };
    }
}
