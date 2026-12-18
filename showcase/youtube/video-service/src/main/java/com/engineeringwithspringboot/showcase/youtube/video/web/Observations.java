package com.engineeringwithspringboot.showcase.youtube.video.web;

import io.micrometer.observation.ObservationPredicate;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.exporter.SpanExportingPredicate;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.server.observation.ServerRequestObservationContext;

/**
 * Keeps traces to work someone asked for. Without this, every run of a scheduled task and every health probe starts
 * its own empty trace, and in Jaeger they bury the requests.
 */
@Configuration(proxyBeanMethods = false)
class Observations {

    /** The jobs' questions to Redis: client calls that no request started. (No parent is sixteen zeros.) */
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
                var path = server.getCarrier().getRequestURI();
                return !path.startsWith("/actuator") && !path.equals("/internal/clips/waiting");    // asked every 30 s
            }
            return true;
        };
    }
}
