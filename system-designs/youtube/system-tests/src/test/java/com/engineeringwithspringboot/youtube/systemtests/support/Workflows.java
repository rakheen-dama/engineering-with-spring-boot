package com.engineeringwithspringboot.youtube.systemtests.support;

import io.temporal.api.common.v1.WorkflowExecution;
import io.temporal.api.enums.v1.WorkflowExecutionStatus;
import io.temporal.api.workflowservice.v1.DescribeWorkflowExecutionRequest;
import io.temporal.serviceclient.WorkflowServiceStubs;
import io.temporal.serviceclient.WorkflowServiceStubsOptions;
import java.util.UUID;

/** What Temporal itself reports about a video's processing workflow (its id is {@code process-<videoId>}). */
public final class Workflows {

    /**
     * A run's status, how big its history grew, and the attempt of its pending workflow task (above 1: the workflow's
     * code ran and its result was refused, again and again; Temporal retries it forever).
     */
    public record Run(WorkflowExecutionStatus status, long historyEvents, long historyBytes, int workflowTaskAttempt) {

        public boolean closed() {
            return status != WorkflowExecutionStatus.WORKFLOW_EXECUTION_STATUS_RUNNING;
        }

        /** Running, but its workflow task keeps failing: it will not get anywhere. */
        public boolean stuck() {
            return !closed() && workflowTaskAttempt >= 3;
        }
    }

    private static final WorkflowServiceStubs SERVICE = WorkflowServiceStubs.newServiceStubs(
            WorkflowServiceStubsOptions.newBuilder().setTarget(Infra.temporal()).build());

    private Workflows() {
    }

    /** The latest run of the video's workflow; empty while it hasn't started (storage's event is on its way). */
    public static java.util.Optional<Run> find(UUID videoId) {
        try {
            return java.util.Optional.of(describe(videoId));
        } catch (io.grpc.StatusRuntimeException e) {
            if (e.getStatus().getCode() == io.grpc.Status.Code.NOT_FOUND) {
                return java.util.Optional.empty();
            }
            throw e;
        }
    }

    /** The latest run of the video's workflow. */
    public static Run describe(UUID videoId) {
        return describe("process-" + videoId);
    }

    /** The latest run of a workflow, by its id. */
    public static Run describe(String workflowId) {
        var description = SERVICE.blockingStub().describeWorkflowExecution(DescribeWorkflowExecutionRequest.newBuilder()
                .setNamespace("default")
                .setExecution(WorkflowExecution.newBuilder().setWorkflowId(workflowId))
                .build());
        var info = description.getWorkflowExecutionInfo();
        return new Run(info.getStatus(), info.getHistoryLength(), info.getHistorySizeBytes(),
                description.hasPendingWorkflowTask() ? description.getPendingWorkflowTask().getAttempt() : 0);
    }
}
