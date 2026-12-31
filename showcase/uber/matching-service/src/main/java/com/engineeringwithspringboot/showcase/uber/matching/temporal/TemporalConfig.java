package com.engineeringwithspringboot.showcase.uber.matching.temporal;

import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.opentracingshim.OpenTracingShim;
import io.temporal.client.WorkflowClient;
import io.temporal.opentracing.OpenTracingOptions;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * One trace per ride: from the rider's request through the event and the search to every offer. Temporal's SDK traces through
 * OpenTracing; OpenTelemetry's shim for that is deprecated, but it is the one Temporal's own module uses.
 */
@Configuration(proxyBeanMethods = false)
class TemporalConfig {

    @Bean
    @SuppressWarnings("deprecation")
    OpenTracingOptions temporalTracing(ObjectProvider<OpenTelemetry> openTelemetry) {
        return OpenTracingOptions.newBuilder()
                .setTracer(OpenTracingShim.createTracerShim(openTelemetry.getIfAvailable(OpenTelemetry::noop)))
                .build();
    }

    @Bean
    WorkflowClient temporalClient(TemporalLink link) {
        return link.client();
    }
}
