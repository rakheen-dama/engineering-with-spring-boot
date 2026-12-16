package com.engineeringwithspringboot.youtube.processing.temporal;

import com.engineeringwithspringboot.youtube.processing.ProcessingProperties;
import com.engineeringwithspringboot.youtube.processing.workflow.ProcessVideoWorkflowImpl;
import com.engineeringwithspringboot.youtube.processing.workflow.ProcessingActivitiesImpl;
import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.opentracingshim.OpenTracingShim;
import io.temporal.client.WorkflowClient;
import io.temporal.client.WorkflowClientOptions;
import io.temporal.serviceclient.WorkflowServiceStubs;
import io.temporal.serviceclient.WorkflowServiceStubsOptions;
import io.temporal.opentracing.OpenTracingClientInterceptor;
import io.temporal.opentracing.OpenTracingOptions;
import io.temporal.opentracing.OpenTracingWorkerInterceptor;
import io.temporal.worker.WorkerFactory;
import io.temporal.worker.WorkerFactoryOptions;
import io.temporal.worker.WorkerOptions;
import java.util.concurrent.TimeUnit;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.SmartLifecycle;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Temporal, wired by hand rather than with its Spring Boot starter: a client, and a worker that runs the workflow
 * and its activities on one task queue, at most {@code transcode-slots} activities (ffmpeg processes) at once. Both
 * carry Temporal's tracing interceptor, on Boot's OpenTelemetry: a video's trace runs from the storage event through
 * the workflow and every activity (the transcodes side by side) to the calls to video-service.
 */
@Configuration
class TemporalConfig {

    @Bean(destroyMethod = "shutdown")
    WorkflowServiceStubs temporalService(ProcessingProperties properties) {
        return WorkflowServiceStubs.newServiceStubs(WorkflowServiceStubsOptions.newBuilder()
                .setTarget(properties.temporal().target())
                .build());
    }

    /**
     * OTel deprecates its OpenTracing shim, but it is how Temporal's Java SDK traces onto OpenTelemetry: its own
     * temporal-opentelemetry module depends on the same shim.
     */
    @Bean
    @SuppressWarnings("deprecation")
    OpenTracingOptions temporalTracing(ObjectProvider<OpenTelemetry> openTelemetry) {
        return OpenTracingOptions.newBuilder()
                .setTracer(OpenTracingShim.createTracerShim(openTelemetry.getIfAvailable(OpenTelemetry::noop)))
                .build();
    }

    @Bean
    WorkflowClient workflowClient(WorkflowServiceStubs service, ProcessingProperties properties,
                                  OpenTracingOptions tracing) {
        return WorkflowClient.newInstance(service, WorkflowClientOptions.newBuilder()
                .setNamespace(properties.temporal().namespace())
                .setInterceptors(new OpenTracingClientInterceptor(tracing))
                .build());
    }

    @Bean
    Workers workers(WorkflowClient client, ProcessingActivitiesImpl activities, ProcessingProperties properties,
                    OpenTracingOptions tracing) {
        return new Workers(client, activities, properties.temporal(), tracing);
    }

    /**
     * Starts polling once the context is up. When it closes, stops at once: running activities are interrupted, as a
     * crash would, and Temporal retries them on another worker.
     */
    static final class Workers implements SmartLifecycle {

        private final WorkerFactory factory;
        private final boolean enabled;
        private volatile boolean running;

        Workers(WorkflowClient client, ProcessingActivitiesImpl activities, ProcessingProperties.Temporal settings,
                OpenTracingOptions tracing) {
            this.enabled = settings.workersEnabled();
            this.factory = WorkerFactory.newInstance(client, WorkerFactoryOptions.newBuilder()
                    .setWorkerInterceptors(new OpenTracingWorkerInterceptor(tracing))
                    .build());
            var worker = factory.newWorker(settings.taskQueue(), WorkerOptions.newBuilder()
                    .setMaxConcurrentActivityExecutionSize(settings.transcodeSlots())
                    .build());
            worker.registerWorkflowImplementationTypes(ProcessVideoWorkflowImpl.class);
            worker.registerActivitiesImplementations(activities);
        }

        @Override
        public void start() {
            if (enabled) {
                factory.start();
            }
            running = true;
        }

        @Override
        public void stop() {
            if (enabled) {
                factory.shutdownNow();
                factory.awaitTermination(10, TimeUnit.SECONDS);
            }
            running = false;
        }

        @Override
        public boolean isRunning() {
            return running;
        }
    }
}
