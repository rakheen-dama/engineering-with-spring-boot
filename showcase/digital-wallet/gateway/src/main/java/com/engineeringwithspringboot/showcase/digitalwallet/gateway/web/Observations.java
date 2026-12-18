package com.engineeringwithspringboot.showcase.digitalwallet.gateway.web;

import io.micrometer.observation.ObservationPredicate;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.server.observation.ServerRequestObservationContext;

/** Keeps traces to work someone asked for: without this, every health probe starts its own, and they bury the requests. */
@Configuration(proxyBeanMethods = false)
class Observations {

    @Bean
    ObservationPredicate quietObservations() {
        return (name, context) -> !(context instanceof ServerRequestObservationContext server)
                || !server.getCarrier().getRequestURI().startsWith("/actuator");
    }
}
