package com.engineeringwithspringboot.temporal.holds;

import com.engineeringwithspringboot.temporal.WorkerSpec;
import io.temporal.client.WorkflowClient;
import io.temporal.client.WorkflowOptions;
import io.temporal.worker.Worker;
import io.temporal.worker.WorkerOptions;
import java.time.Duration;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** One implementation of {@link HoldWorkflow} on its own task queue, served by a worker with four activity slots. */
public abstract class HoldStrategy implements WorkerSpec {

    /** Small on purpose, so the episode runs out of slots with a handful of holds. The SDK default is 200. */
    public static final int ACTIVITY_SLOTS = 4;

    protected final WorkflowClient client;
    protected final JdbcClient jdbc;
    private final HoldActivitiesImpl activities;
    private final String key;
    private final Class<? extends HoldWorkflow> implementation;

    HoldStrategy(WorkflowClient client, JdbcClient jdbc, HoldActivitiesImpl activities, String key,
                 Class<? extends HoldWorkflow> implementation) {
        this.client = client;
        this.jdbc = jdbc;
        this.activities = activities;
        this.key = key;
        this.implementation = implementation;
    }

    @Override
    public String taskQueue() {
        return key;
    }

    @Override
    public WorkerOptions options() {
        return WorkerOptions.newBuilder().setMaxConcurrentActivityExecutionSize(ACTIVITY_SLOTS).build();
    }

    @Override
    public void register(Worker worker) {
        worker.registerWorkflowImplementationTypes(implementation);
        worker.registerActivitiesImplementations(activities);
    }

    public String hold(String holdId, Duration holdFor) {
        var workflowId = key + "-" + holdId;
        var workflow = client.newWorkflowStub(HoldWorkflow.class, WorkflowOptions.newBuilder()
                .setWorkflowId(workflowId).setTaskQueue(key).build());
        WorkflowClient.start(workflow::hold, holdId, holdFor);
        return workflowId;
    }

    /** The payment provider's callback. */
    public abstract void paid(String holdId);

    String workflowId(String holdId) {
        return key + "-" + holdId;
    }

    @Component("hold-in-activity")
    static class InActivity extends HoldStrategy {
        InActivity(WorkflowClient client, JdbcClient jdbc, HoldActivitiesImpl activities) {
            super(client, jdbc, activities, "hold-in-activity", ActivityHold.class);
        }

        @Override
        public void paid(String holdId) {
            jdbc.sql("UPDATE holds SET paid = true WHERE hold_id = ?").param(holdId).update();
        }
    }

    @Component("durable-timer")
    static class DurableTimer extends HoldStrategy {
        DurableTimer(WorkflowClient client, JdbcClient jdbc, HoldActivitiesImpl activities) {
            super(client, jdbc, activities, "durable-timer", DurableTimerHold.class);
        }

        @Override
        public void paid(String holdId) {
            client.newWorkflowStub(HoldWorkflow.class, workflowId(holdId)).paid();
        }
    }
}
