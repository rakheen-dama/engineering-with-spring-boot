package com.engineeringwithspringboot.multistep.temporal;

import com.engineeringwithspringboot.multistep.MultiStepProperties;
import com.engineeringwithspringboot.multistep.loyalty.LoyaltyActivitiesImpl;
import com.engineeringwithspringboot.multistep.loyalty.LoyaltyWorkflowImpl;
import io.temporal.client.WorkflowClient;
import io.temporal.worker.WorkerFactory;
import java.util.concurrent.TimeUnit;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

/**
 * The worker: the process that hosts our workflow and activity code and polls
 * Temporal for tasks. Temporal itself never runs our code. Stopping and starting
 * this is what a deploy or a crash looks like to a workflow.
 */
@Component
public class TemporalWorkers implements SmartLifecycle {

    private final WorkflowClient client;
    private final OrderActivitiesImpl activities;
    private final LoyaltyActivitiesImpl loyaltyActivities;
    private final MultiStepProperties.Temporal settings;
    private volatile WorkerFactory factory;

    public TemporalWorkers(WorkflowClient client, OrderActivitiesImpl activities, LoyaltyActivitiesImpl loyaltyActivities,
                           MultiStepProperties properties) {
        this.client = client;
        this.activities = activities;
        this.loyaltyActivities = loyaltyActivities;
        this.settings = properties.temporal();
    }

    @Override
    public synchronized void start() {
        if (!settings.workerEnabled() || factory != null) {
            return;
        }
        var newFactory = WorkerFactory.newInstance(client);
        var worker = newFactory.newWorker(settings.taskQueue());
        worker.registerWorkflowImplementationTypes(OrderWorkflowImpl.class, LoyaltyWorkflowImpl.class);
        worker.registerActivitiesImplementations(activities, loyaltyActivities);
        newFactory.start();
        factory = newFactory;
    }

    @Override
    public synchronized void stop() {
        if (factory == null) {
            return;
        }
        factory.shutdownNow();
        factory.awaitTermination(10, TimeUnit.SECONDS);
        factory = null;
    }

    @Override
    public boolean isRunning() {
        return factory != null;
    }
}
