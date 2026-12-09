package com.engineeringwithspringboot.temporal;

import io.temporal.api.common.v1.WorkflowExecution;
import io.temporal.api.enums.v1.EventType;
import io.temporal.api.enums.v1.TaskQueueType;
import io.temporal.api.history.v1.HistoryEvent;
import io.temporal.api.taskqueue.v1.TaskQueue;
import io.temporal.api.workflowservice.v1.DescribeTaskQueueRequest;
import io.temporal.api.workflowservice.v1.DescribeWorkflowExecutionRequest;
import io.temporal.api.workflowservice.v1.DescribeWorkflowExecutionResponse;
import io.temporal.client.WorkflowClient;
import io.temporal.serviceclient.WorkflowServiceStubs;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * What Temporal itself reports about a workflow: its event history, the server's description of
 * the execution (status, history length, pending activities) and a task queue's backlog. The
 * contracts assert on these, never on wall-clock timings.
 */
@Component
public class TemporalReports {

    private final WorkflowClient client;
    private final WorkflowServiceStubs service;
    private final String namespace;

    TemporalReports(WorkflowClient client, WorkflowServiceStubs service, TemporalProperties properties) {
        this.client = client;
        this.service = service;
        this.namespace = properties.namespace();
    }

    /** Every event of the latest run, oldest first. */
    public List<HistoryEvent> history(String workflowId) {
        return client.fetchHistory(workflowId).getEvents();
    }

    public List<HistoryEvent> events(String workflowId, EventType type) {
        return history(workflowId).stream().filter(e -> e.getEventType() == type).toList();
    }

    public DescribeWorkflowExecutionResponse describe(String workflowId) {
        return service.blockingStub().describeWorkflowExecution(DescribeWorkflowExecutionRequest.newBuilder()
                .setNamespace(namespace)
                .setExecution(WorkflowExecution.newBuilder().setWorkflowId(workflowId))
                .build());
    }

    /** Tasks waiting in a queue for a worker to poll them (Matching's approximate count). */
    public long backlog(String taskQueue, TaskQueueType type) {
        return service.blockingStub().describeTaskQueue(DescribeTaskQueueRequest.newBuilder()
                        .setNamespace(namespace)
                        .setTaskQueue(TaskQueue.newBuilder().setName(taskQueue))
                        .setTaskQueueType(type)
                        .setReportStats(true)
                        .build())
                .getStats().getApproximateBacklogCount();
    }
}
