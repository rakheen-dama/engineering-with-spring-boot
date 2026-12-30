package com.engineeringwithspringboot.showcase.uber.ride.web;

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
 * Keeps traces to work someone asked for: else every run of a job and every health probe starts an empty one of its own. And
 * keeps out of them where people are and where they go.
 */
@Configuration(proxyBeanMethods = false)
class Observations {

    @Bean
    ObservationPredicate quietObservations() {
        return (name, context) -> !name.equals("tasks.scheduled.execution")
                && !(context instanceof ServerRequestObservationContext server
                        && server.getCarrier().getRequestURI().startsWith("/actuator"));
    }

    /** Without the query: the maps are asked with two places in it. */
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
