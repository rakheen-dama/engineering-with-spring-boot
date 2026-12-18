package com.engineeringwithspringboot.showcase.paymentsystem.gateway.web;

import io.lettuce.core.protocol.CommandType;
import io.lettuce.core.tracing.LettuceObservationContext;
import io.micrometer.common.KeyValue;
import io.micrometer.observation.ObservationFilter;
import io.micrometer.observation.ObservationPredicate;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.server.observation.ServerRequestObservationContext;

/**
 * Keeps traces to work someone asked for. Without this, every run of a scheduled task and every health probe starts
 * its own empty trace, and in Jaeger they bury the requests. Work a scheduled task does for a payment still gets its
 * span: it continues the trace stored with the row ({@code traceparent}).
 */
@Configuration(proxyBeanMethods = false)
class Observations {

    @Bean
    ObservationPredicate quietObservations() {
        return (name, context) -> {
            if (name.equals("tasks.scheduled.execution")) {
                return false;
            }
            if (context instanceof LettuceObservationContext redis && redis.hasCommand()
                    && redis.getRequiredCommand().getType() == CommandType.INFO) {
                return false;                           // the readiness probe's question to Redis
            }
            if (context instanceof ServerRequestObservationContext server) {
                return !server.getCarrier().getRequestURI().startsWith("/actuator");
            }
            return true;
        };
    }

    /** The one place an address with a card number in it is still written down: {@link PlainPaths} refuses it. */
    @Bean
    ObservationFilter noCardNumbers() {
        return context -> {
            var url = context instanceof ServerRequestObservationContext
                    ? context.getHighCardinalityKeyValue("http.url") : null;
            return url == null ? context
                    : context.addHighCardinalityKeyValue(KeyValue.of("http.url", CardNumbers.mask(url.getValue())));
        };
    }
}
