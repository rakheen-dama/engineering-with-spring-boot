package com.engineeringwithspringboot.temporal.deploys;

import com.engineeringwithspringboot.temporal.TemporalProperties;
import io.grpc.StatusRuntimeException;
import io.temporal.api.deployment.v1.WorkerDeploymentInfo;
import io.temporal.api.deployment.v1.WorkerDeploymentVersion;
import io.temporal.api.enums.v1.TaskQueueType;
import io.temporal.api.enums.v1.RoutingConfigUpdateState;
import io.temporal.api.workflowservice.v1.DescribeWorkerDeploymentRequest;
import io.temporal.api.workflowservice.v1.DescribeWorkerDeploymentResponse;
import io.temporal.api.workflowservice.v1.DescribeWorkerDeploymentVersionRequest;
import io.temporal.api.workflowservice.v1.SetWorkerDeploymentCurrentVersionRequest;
import io.temporal.serviceclient.WorkflowServiceStubs;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/**
 * The Worker Deployment API, which the Java SDK leaves to raw gRPC (or the CLI:
 * {@code temporal worker deployment set-current-version}). A version exists once one of its pollers
 * has been seen, but a worker's workflow poller and activity poller register separately, and the
 * server refuses a new current version that lacks a task queue the old one served ("missing active
 * task queues"). So {@link #makeCurrent} waits until the version serves both kinds of task, then
 * until the routing change has reached every task queue.
 */
@Component
public class Deployments {

    private static final Duration PATIENCE = Duration.ofSeconds(30);

    private final WorkflowServiceStubs service;
    private final String namespace;

    Deployments(WorkflowServiceStubs service, TemporalProperties properties) {
        this.service = service;
        this.namespace = properties.namespace();
    }

    public Optional<WorkerDeploymentInfo> describe(String deployment) {
        return describeResponse(deployment).map(DescribeWorkerDeploymentResponse::getWorkerDeploymentInfo);
    }

    /** Routes new workflows on the deployment's task queues to this build. */
    public void makeCurrent(String deployment, String buildId) {
        awaitTrue("version " + buildId + " polling for workflow and activity tasks", () -> pollsBothKinds(deployment, buildId));
        var registered = await(deployment, d -> d.getWorkerDeploymentInfo().getVersionSummariesList().stream()
                .anyMatch(v -> v.getDeploymentVersion().getBuildId().equals(buildId)));
        service.blockingStub().setWorkerDeploymentCurrentVersion(SetWorkerDeploymentCurrentVersionRequest.newBuilder()
                .setNamespace(namespace)
                .setDeploymentName(deployment)
                .setBuildId(buildId)
                .setConflictToken(registered.getConflictToken())
                .build());
        await(deployment, d -> d.getWorkerDeploymentInfo().getRoutingConfig().getCurrentDeploymentVersion().getBuildId().equals(buildId)
                && d.getWorkerDeploymentInfo().getRoutingConfigUpdateState() != RoutingConfigUpdateState.ROUTING_CONFIG_UPDATE_STATE_IN_PROGRESS);
    }

    private boolean pollsBothKinds(String deployment, String buildId) {
        try {
            var types = service.blockingStub().describeWorkerDeploymentVersion(DescribeWorkerDeploymentVersionRequest.newBuilder()
                            .setNamespace(namespace)
                            .setDeploymentVersion(WorkerDeploymentVersion.newBuilder().setDeploymentName(deployment).setBuildId(buildId))
                            .build())
                    .getWorkerDeploymentVersionInfo().getTaskQueueInfosList().stream()
                    .map(q -> q.getType()).collect(Collectors.toSet());
            return types.containsAll(Set.of(TaskQueueType.TASK_QUEUE_TYPE_WORKFLOW, TaskQueueType.TASK_QUEUE_TYPE_ACTIVITY));
        } catch (StatusRuntimeException notYet) {
            return false; // NOT_FOUND until the version's first poller is seen
        }
    }

    private DescribeWorkerDeploymentResponse await(String deployment, Predicate<DescribeWorkerDeploymentResponse> done) {
        awaitTrue("deployment " + deployment, () -> describeResponse(deployment).filter(done).isPresent());
        return describeResponse(deployment).orElseThrow();
    }

    private static void awaitTrue(String what, BooleanSupplier done) {
        var deadline = Instant.now().plus(PATIENCE);
        while (!done.getAsBoolean()) {
            if (Instant.now().isAfter(deadline)) throw new IllegalStateException(what + ": not ready after " + PATIENCE);
            try {
                Thread.sleep(200);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            }
        }
    }

    private Optional<DescribeWorkerDeploymentResponse> describeResponse(String deployment) {
        try {
            return Optional.of(service.blockingStub().describeWorkerDeployment(DescribeWorkerDeploymentRequest.newBuilder()
                    .setNamespace(namespace).setDeploymentName(deployment).build()));
        } catch (StatusRuntimeException notYet) {
            return Optional.empty(); // NOT_FOUND until the first worker of the deployment polls
        }
    }
}
