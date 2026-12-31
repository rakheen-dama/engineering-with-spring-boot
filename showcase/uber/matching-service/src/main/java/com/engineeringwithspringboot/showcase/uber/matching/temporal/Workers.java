package com.engineeringwithspringboot.showcase.uber.matching.temporal;

import com.engineeringwithspringboot.showcase.uber.matching.MatchingProperties;
import com.engineeringwithspringboot.showcase.uber.matching.search.BatchWorkflowImpl;
import com.engineeringwithspringboot.showcase.uber.matching.search.MatchWorkflowImpl;
import com.engineeringwithspringboot.showcase.uber.matching.search.SearchSteps;
import io.temporal.client.WorkflowClient;
import io.temporal.client.WorkflowClientOptions;
import io.temporal.opentracing.OpenTracingOptions;
import io.temporal.opentracing.OpenTracingWorkerInterceptor;
import io.temporal.serviceclient.WorkflowServiceStubs;
import io.temporal.worker.WorkerFactory;
import io.temporal.worker.WorkerFactoryOptions;
import io.temporal.worker.WorkerOptions;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

/**
 * Does the work that Temporal hands out: searches, batches and their steps. Starts in the background, so the service comes up
 * without Temporal. When the service stops, it takes nothing new and finishes what it has begun, 10 s at most: then no step has to
 * be done twice, and the next worker goes on at once instead of waiting for this one's time limits.
 */
@Component
class Workers implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(Workers.class);
    private static final int FINISH_WITHIN = 10;                          // s

    private final WorkflowServiceStubs service;
    private final WorkerFactory factory;
    private Thread starting;

    Workers(MatchingProperties properties, SearchSteps steps, OpenTracingOptions tracing, Polls polls) {
        this.service = WorkflowServiceStubs.newServiceStubs(
                TemporalLink.options(properties).setGrpcClientInterceptors(List.of(polls)).build());
        var client = WorkflowClient.newInstance(service,
                WorkflowClientOptions.newBuilder().setNamespace(properties.temporal().namespace()).build());
        this.factory = WorkerFactory.newInstance(client, WorkerFactoryOptions.newBuilder()
                .setUsingVirtualWorkflowThreads(true)
                .setMaxWorkflowThreadCount(2_000)                         // a batch answers its 100 riders on a thread each
                .setWorkerInterceptors(new OpenTracingWorkerInterceptor(tracing))
                .build());
        var worker = factory.newWorker(properties.temporal().taskQueue(), WorkerOptions.newBuilder()
                .setUsingVirtualThreadsOnActivityWorker(true)
                .setUsingVirtualThreadsOnLocalActivityWorker(true)
                .build());
        worker.registerWorkflowImplementationTypes(MatchWorkflowImpl.class, BatchWorkflowImpl.class);
        worker.registerActivitiesImplementations(steps);
    }

    @Override
    public synchronized void start() {
        starting = Thread.ofVirtual().name("workers-starting").start(() -> {
            while (!Thread.currentThread().isInterrupted()) {
                try {
                    factory.start();
                    log.info("working on searches");
                    return;
                } catch (RuntimeException e) {
                    pause();
                }
            }
        });
    }

    private static void pause() {
        try {
            Thread.sleep(1000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Override
    public synchronized void stop() {
        starting.interrupt();
        factory.shutdown();
        factory.awaitTermination(FINISH_WITHIN, TimeUnit.SECONDS);
        if (!factory.isTerminated()) {
            log.warn("stopping with work unfinished: another worker does it again");
            factory.shutdownNow();
        }
        service.shutdownNow();
        starting = null;
    }

    @Override
    public synchronized boolean isRunning() {
        return starting != null;
    }

    /** Before the listeners when it starts, after them when it stops. */
    @Override
    public int getPhase() {
        return 0;
    }
}
