package com.engineeringwithspringboot.showcase.instagram.processing.runs;

import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.opentracingshim.OpenTracingShim;
import io.temporal.common.interceptors.ActivityInboundCallsInterceptor;
import io.temporal.common.interceptors.WorkerInterceptorBase;
import io.temporal.common.interceptors.WorkflowInboundCallsInterceptor;
import io.temporal.common.interceptors.WorkflowInboundCallsInterceptorBase;
import io.temporal.opentracing.OpenTracingOptions;
import io.temporal.opentracing.OpenTracingWorkerInterceptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * One trace per draft: from storage's event through the run and its tasks to the calls to post-service. Temporal's SDK traces
 * through OpenTracing; OpenTelemetry's shim for that is deprecated, but it is the one Temporal's own module uses.
 */
@Configuration(proxyBeanMethods = false)
class Tracing {

    @Bean
    @SuppressWarnings("deprecation")
    OpenTracingOptions temporalTracing(ObjectProvider<OpenTelemetry> openTelemetry) {
        return OpenTracingOptions.newBuilder()
                .setTracer(OpenTracingShim.createTracerShim(openTelemetry.getIfAvailable(OpenTelemetry::noop)))
                .build();
    }

    /** Temporal's, but without a trace for every time a page asks how far a video is. */
    static final class Worker extends WorkerInterceptorBase {

        private final OpenTracingWorkerInterceptor all;

        Worker(OpenTracingOptions options) {
            this.all = new OpenTracingWorkerInterceptor(options);
        }

        @Override
        public WorkflowInboundCallsInterceptor interceptWorkflow(WorkflowInboundCallsInterceptor next) {
            return new WorkflowInboundCallsInterceptorBase(all.interceptWorkflow(next)) {

                @Override
                public QueryOutput handleQuery(QueryInput input) {
                    return next.handleQuery(input);
                }
            };
        }

        @Override
        public ActivityInboundCallsInterceptor interceptActivity(ActivityInboundCallsInterceptor next) {
            return all.interceptActivity(next);
        }
    }
}
