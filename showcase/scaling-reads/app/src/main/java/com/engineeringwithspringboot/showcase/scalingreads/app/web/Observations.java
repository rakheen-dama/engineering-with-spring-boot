package com.engineeringwithspringboot.showcase.scalingreads.app.web;

import io.micrometer.observation.ObservationPredicate;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.exporter.SpanExportingPredicate;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.server.observation.ServerRequestObservationContext;

/**
 * Keeps traces to work someone asked for. Without this, every sweep and every health probe starts its own empty
 * trace, and in Jaeger they bury the requests.
 */
@Configuration(proxyBeanMethods = false)
class Observations {

    /**
     * Asking Redis whether it is back, and marking copies for the sweeper: client calls that no request started. (No parent is
     * sixteen zeros.)
     */
    @Bean
    SpanExportingPredicate onlyWhatARequestStarted() {
        return span -> span.getKind() != Span.Kind.CLIENT || span.getParentId() != null && !span.getParentId().matches("0*");
    }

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
