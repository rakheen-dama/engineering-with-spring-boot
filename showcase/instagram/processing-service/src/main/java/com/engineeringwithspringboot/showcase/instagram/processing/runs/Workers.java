package com.engineeringwithspringboot.showcase.instagram.processing.runs;

import com.engineeringwithspringboot.showcase.instagram.processing.ProcessingProperties;
import com.engineeringwithspringboot.showcase.instagram.processing.draft.PhotoWork;
import com.engineeringwithspringboot.showcase.instagram.processing.draft.PrepareMediaRun;
import com.engineeringwithspringboot.showcase.instagram.processing.draft.Queues;
import com.engineeringwithspringboot.showcase.instagram.processing.draft.StepWork;
import com.engineeringwithspringboot.showcase.instagram.processing.draft.VideoWork;
import io.grpc.StatusRuntimeException;
import io.temporal.client.WorkflowClient;
import io.temporal.client.WorkflowClientOptions;
import io.temporal.opentracing.OpenTracingOptions;
import io.temporal.serviceclient.WorkflowServiceStubs;
import io.temporal.worker.WorkerFactory;
import io.temporal.worker.WorkerFactoryOptions;
import io.temporal.worker.WorkerOptions;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

/**
 * Does the work that Temporal hands out. Starts in the background: the service comes up without Temporal, and begins as soon as
 * it is there. When the service stops, what is running is interrupted and done again by the next worker, as after a crash,
 * only sooner.
 */
@Component
class Workers implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(Workers.class);

    private final WorkflowServiceStubs service;
    private final WorkerFactory factory;
    private Thread starting;

    Workers(ProcessingProperties properties, StepWork stepWork, PhotoWork photoWork, VideoWork videoWork, OpenTracingOptions tracing) {
        this.service = WorkflowServiceStubs.newServiceStubs(TemporalLink.options(properties).build());
        var client = WorkflowClient.newInstance(service,
                WorkflowClientOptions.newBuilder().setNamespace(properties.temporal().namespace()).build());
        this.factory = WorkerFactory.newInstance(client, WorkerFactoryOptions.newBuilder()
                .setWorkflowCacheSize(50)
                .setUsingVirtualWorkflowThreads(true)
                .setWorkerInterceptors(new Tracing.Worker(tracing))
                .build());
        var steps = factory.newWorker(Queues.STEPS, options(20));
        steps.registerWorkflowImplementationTypes(PrepareMediaRun.class);
        steps.registerActivitiesImplementations(stepWork);
        factory.newWorker(Queues.PHOTOS, options(properties.temporal().photoSlots())).registerActivitiesImplementations(photoWork);
        factory.newWorker(Queues.VIDEOS, options(properties.temporal().videoSlots())).registerActivitiesImplementations(videoWork);
    }

    /** Signs of life are sent at once, not collected for 8 s: what they note has to be there when this process is killed. */
    private static WorkerOptions options(int tasksAtOnce) {
        return WorkerOptions.newBuilder()
                .setMaxConcurrentActivityExecutionSize(tasksAtOnce)
                .setMaxHeartbeatThrottleInterval(Duration.ofMillis(1))
                .setUsingVirtualThreadsOnActivityWorker(true)
                .build();
    }

    @Override
    public synchronized void start() {
        starting = Thread.ofVirtual().name("workers-starting").start(() -> {
            while (!Thread.currentThread().isInterrupted()) {
                try {
                    factory.start();
                    log.info("working on photos and videos");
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
        try {
            factory.shutdownNow();
            factory.awaitTermination(10, TimeUnit.SECONDS);
        } catch (StatusRuntimeException e) {                       // it says goodbye to Temporal, which may be away
            log.info("stopping without Temporal: what was running is done again once it is back");
        } finally {
            service.shutdownNow();
            starting = null;
        }
    }

    @Override
    public synchronized boolean isRunning() {
        return starting != null;
    }
}
