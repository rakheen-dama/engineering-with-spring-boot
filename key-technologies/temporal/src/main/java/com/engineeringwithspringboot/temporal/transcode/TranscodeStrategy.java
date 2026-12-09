package com.engineeringwithspringboot.temporal.transcode;

import com.engineeringwithspringboot.temporal.WorkerSpec;
import io.temporal.client.WorkflowClient;
import io.temporal.client.WorkflowOptions;
import io.temporal.worker.Worker;
import org.springframework.stereotype.Component;

/** One transcoding workflow on its own task queue. Its activities all run on {@link TranscodeFleet}'s queue. */
public class TranscodeStrategy implements WorkerSpec {

    private final WorkflowClient client;
    private final String key;
    private final Class<? extends TranscodeWorkflow> implementation;

    TranscodeStrategy(WorkflowClient client, String key, Class<? extends TranscodeWorkflow> implementation) {
        this.client = client;
        this.key = key;
        this.implementation = implementation;
    }

    @Override
    public String taskQueue() {
        return "transcode-" + key;
    }

    @Override
    public void register(Worker worker) {
        worker.registerWorkflowImplementationTypes(implementation);
    }

    public String transcode(String videoId, int segments) {
        var workflowId = taskQueue() + "-" + videoId;
        var workflow = client.newWorkflowStub(TranscodeWorkflow.class, WorkflowOptions.newBuilder()
                .setWorkflowId(workflowId).setTaskQueue(taskQueue()).build());
        WorkflowClient.start(workflow::transcode, videoId, segments);
        return workflowId;
    }

    @Component("sequential")
    static class Sequential extends TranscodeStrategy {
        Sequential(WorkflowClient client) {
            super(client, "sequential", SequentialTranscode.class);
        }
    }

    @Component("parallel")
    static class Parallel extends TranscodeStrategy {
        Parallel(WorkflowClient client) {
            super(client, "parallel", ParallelTranscode.class);
        }
    }
}
