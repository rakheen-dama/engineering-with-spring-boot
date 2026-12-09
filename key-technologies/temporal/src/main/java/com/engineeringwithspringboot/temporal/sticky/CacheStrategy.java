package com.engineeringwithspringboot.temporal.sticky;

import com.engineeringwithspringboot.temporal.TemporalProperties;
import com.uber.m3.tally.RootScopeBuilder;
import com.uber.m3.tally.Scope;
import io.temporal.client.WorkflowClient;
import io.temporal.client.WorkflowClientOptions;
import io.temporal.client.WorkflowOptions;
import io.temporal.serviceclient.WorkflowServiceStubs;
import io.temporal.serviceclient.WorkflowServiceStubsOptions;
import io.temporal.worker.WorkerFactory;
import io.temporal.worker.WorkerFactoryOptions;
import java.util.concurrent.TimeUnit;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

/**
 * A worker process of its own, so it can have its own workflow cache size and its own SDK
 * counters. The cache is a worker-wide setting ({@link WorkerFactoryOptions}), not per queue.
 */
public abstract class CacheStrategy implements SmartLifecycle {

    private final TemporalProperties properties;
    private final String key;
    private final int cacheSize;
    private final SdkCounters counters = new SdkCounters();
    private volatile WorkflowServiceStubs service;
    private volatile WorkflowClient client;
    private volatile WorkerFactory factory;

    CacheStrategy(TemporalProperties properties, String key, int cacheSize) {
        this.properties = properties;
        this.key = key;
        this.cacheSize = cacheSize;
    }

    @Override
    public synchronized void start() {
        if (factory != null) return;
        Scope scope = new RootScopeBuilder().reporter(counters).reportEvery(com.uber.m3.util.Duration.ofMillis(100));
        service = WorkflowServiceStubs.newServiceStubs(WorkflowServiceStubsOptions.newBuilder()
                .setTarget(properties.target()).setMetricsScope(scope).build());
        client = WorkflowClient.newInstance(service, WorkflowClientOptions.newBuilder().setNamespace(properties.namespace()).build());
        if (!properties.workersEnabled()) return;
        factory = WorkerFactory.newInstance(client, WorkerFactoryOptions.newBuilder().setWorkflowCacheSize(cacheSize).build());
        var worker = factory.newWorker(key);
        worker.registerWorkflowImplementationTypes(StepsWorkflowImpl.class);
        worker.registerActivitiesImplementations((StepActivities) i -> i);
        factory.start();
    }

    @Override
    public synchronized void stop() {
        if (factory != null) {
            factory.shutdownNow();
            factory.awaitTermination(10, TimeUnit.SECONDS);
            factory = null;
        }
        if (service != null) service.shutdown();
    }

    @Override
    public boolean isRunning() {
        return client != null && (factory != null || !properties.workersEnabled());
    }

    public String start(String runId, int steps) {
        var workflowId = key + "-" + runId;
        var workflow = client.newWorkflowStub(StepsWorkflow.class, WorkflowOptions.newBuilder()
                .setWorkflowId(workflowId).setTaskQueue(key).build());
        WorkflowClient.start(workflow::run, steps);
        return workflowId;
    }

    public WorkflowClient client() {
        return client;
    }

    public SdkCounters counters() {
        return counters;
    }

    /** ❌ Room for one run: with several in flight, each workflow task evicts another run's state. */
    @Component("cache-tiny")
    static class Tiny extends CacheStrategy {
        Tiny(TemporalProperties properties) {
            super(properties, "cache-tiny", 1);
        }
    }

    /** The SDK's default, 600 runs, written out. Size it to the runs a worker has in flight at once. */
    @Component("cache-default")
    static class Default extends CacheStrategy {
        Default(TemporalProperties properties) {
            super(properties, "cache-default", 600);
        }
    }
}
