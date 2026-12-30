package com.engineeringwithspringboot.uber.systemtests.support;

import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.uber.city.Place;
import com.engineeringwithspringboot.uber.location.shard.Regions;
import io.temporal.api.enums.v1.EventType;
import io.temporal.api.enums.v1.WorkflowExecutionStatus;
import io.temporal.client.WorkflowClient;
import io.temporal.client.WorkflowExecutionMetadata;
import io.temporal.serviceclient.WorkflowServiceStubs;
import io.temporal.serviceclient.WorkflowServiceStubsOptions;
import java.time.Duration;
import java.util.List;

/** What Temporal reports about the batches of a region (episode 11), once the last of them has ended. */
public final class Batches {

    /** {@code rounds}: how often a driver was chosen for everybody waiting, over all of the region's batches. */
    public record Report(int batches, int failed, int rounds) {
    }

    private static final WorkflowClient TEMPORAL = WorkflowClient.newInstance(WorkflowServiceStubs.newServiceStubs(
            WorkflowServiceStubsOptions.newBuilder().setTarget(Infra.temporal()).build()));

    private Batches() {
    }

    public static Report of(SystemUnderTest system, Place place) {
        var region = system.bean(Service.LOCATION, Regions.class).of(place.lat(), place.lng());
        var query = "WorkflowId = '" + system.taskQueue() + "-batch-" + region + "'";
        List<WorkflowExecutionMetadata> batches = await().atMost(Duration.ofSeconds(20)).pollInterval(Duration.ofMillis(200))
                .until(() -> TEMPORAL.listExecutions(query).toList(), all -> !all.isEmpty() && all.stream()
                        .noneMatch(b -> b.getStatus() == WorkflowExecutionStatus.WORKFLOW_EXECUTION_STATUS_RUNNING));
        int failed = (int) batches.stream()
                .filter(b -> b.getStatus() == WorkflowExecutionStatus.WORKFLOW_EXECUTION_STATUS_FAILED).count();
        int rounds = batches.stream().mapToInt(b -> (int) TEMPORAL
                .fetchHistory(b.getExecution().getWorkflowId(), b.getExecution().getRunId()).getEvents().stream()
                .filter(e -> e.getEventType() == EventType.EVENT_TYPE_ACTIVITY_TASK_SCHEDULED).count()).sum();
        return new Report(batches.size(), failed, rounds);
    }
}
