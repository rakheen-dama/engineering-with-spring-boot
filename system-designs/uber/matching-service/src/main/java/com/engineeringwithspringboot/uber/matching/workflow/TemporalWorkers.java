package com.engineeringwithspringboot.uber.matching.workflow;

import com.engineeringwithspringboot.uber.matching.MatchingProperties;
import com.engineeringwithspringboot.uber.matching.step.Steps;
import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.opentracingshim.OpenTracingShim;
import io.temporal.client.WorkflowClient;
import io.temporal.client.WorkflowClientOptions;
import io.temporal.opentracing.OpenTracingClientInterceptor;
import io.temporal.opentracing.OpenTracingOptions;
import io.temporal.opentracing.OpenTracingWorkerInterceptor;
import io.temporal.serviceclient.WorkflowServiceStubs;
import io.temporal.serviceclient.WorkflowServiceStubsOptions;
import io.temporal.worker.WorkerFactory;
import io.temporal.worker.WorkerFactoryOptions;
import java.util.concurrent.TimeUnit;

/**
 * Temporal, wired by hand rather than with its Spring Boot starter: a client, and a worker for both workflows and their
 * activities on one task queue. Both carry Temporal's tracing interceptor on Boot's OpenTelemetry, so that a ride's trace
 * runs through its search.
 */
public class TemporalWorkers {

    private final WorkflowServiceStubs service;
    private final WorkflowClient client;
    private final WorkerFactory factory;

    /** OTel deprecates its OpenTracing shim, but it is how Temporal's Java SDK traces onto OpenTelemetry. */
    @SuppressWarnings("deprecation")
    public TemporalWorkers(MatchingProperties.Temporal properties, Steps steps, OpenTelemetry telemetry) {
        var tracing = OpenTracingOptions.newBuilder().setTracer(OpenTracingShim.createTracerShim(telemetry)).build();
        this.service = WorkflowServiceStubs.newServiceStubs(WorkflowServiceStubsOptions.newBuilder()
                .setTarget(properties.target()).build());
        this.client = WorkflowClient.newInstance(service, WorkflowClientOptions.newBuilder()
                .setNamespace(properties.namespace()).setInterceptors(new OpenTracingClientInterceptor(tracing)).build());
        this.factory = WorkerFactory.newInstance(client, WorkerFactoryOptions.newBuilder()
                .setWorkerInterceptors(new OpenTracingWorkerInterceptor(tracing)).build());
        var worker = factory.newWorker(properties.taskQueue());
        worker.registerWorkflowImplementationTypes(MatchWorkflowImpl.class, BatchWorkflowImpl.class);
        worker.registerActivitiesImplementations(new MatchActivitiesImpl(steps, client, properties.taskQueue()));
    }

    WorkflowClient client() {
        return client;
    }

    void start() {
        factory.start();
    }

    /** At once, as a crash would: what was running is run again elsewhere. */
    void stop() {
        factory.shutdownNow();
        factory.awaitTermination(5, TimeUnit.SECONDS);
        service.shutdownNow();
    }
}
