package com.engineeringwithspringboot.showcase.instagram.gateway.web;

import io.micrometer.common.KeyValue;
import io.micrometer.observation.ObservationPredicate;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.observation.ClientHttpObservationDocumentation.HighCardinalityKeyNames;
import org.springframework.http.client.observation.ClientRequestObservationContext;
import org.springframework.http.client.observation.ClientRequestObservationConvention;
import org.springframework.http.client.observation.DefaultClientRequestObservationConvention;
import org.springframework.http.server.observation.ServerRequestObservationContext;

/**
 * Keeps traces to work someone asked for: without this, every health probe, and everyone who keeps asking for the
 * system's health, starts their own, and they bury the requests.
 */
@Configuration(proxyBeanMethods = false)
class Observations {

    @Bean
    ObservationPredicate quietObservations() {
        return (name, context) -> !(context instanceof ServerRequestObservationContext server)
                || !askingForHealth(server.getCarrier().getRequestURI());
    }

    private static boolean askingForHealth(String path) {
        return path.startsWith("/actuator") || path.equals(SystemController.HEALTH);
    }

    /** Without the query: what somebody is looking at is nobody's business in a trace. */
    @Bean
    ClientRequestObservationConvention addressesWithoutQuery() {
        return new DefaultClientRequestObservationConvention() {
            @Override
            protected KeyValue requestUri(ClientRequestObservationContext context) {
                var whole = super.requestUri(context).getValue();
                int query = whole.indexOf('?');
                return KeyValue.of(HighCardinalityKeyNames.HTTP_URL, query < 0 ? whole : whole.substring(0, query));
            }
        };
    }
}
