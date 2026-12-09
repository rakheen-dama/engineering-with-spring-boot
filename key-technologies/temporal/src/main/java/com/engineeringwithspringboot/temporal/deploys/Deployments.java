package com.engineeringwithspringboot.temporal.deploys;

import com.engineeringwithspringboot.temporal.TemporalProperties;
import io.grpc.StatusRuntimeException;
import io.temporal.api.deployment.v1.WorkerDeploymentInfo;
import io.temporal.api.enums.v1.RoutingConfigUpdateState;
import io.temporal.api.workflowservice.v1.DescribeWorkerDeploymentRequest;
import io.temporal.api.workflowservice.v1.DescribeWorkerDeploymentResponse;
import io.temporal.api.workflowservice.v1.SetWorkerDeploymentCurrentVersionRequest;
import io.temporal.serviceclient.WorkflowServiceStubs;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.function.Predicate;
import org.springframework.stereotype.Component;

/**
 * The Worker Deployment API, which the Java SDK leaves to raw gRPC (or the CLI:
 * {@code temporal worker deployment set-current-version}). A version exists only once one of its
 * workers has polled, and a routing change takes a moment to reach every task queue, so both
 * calls wait for the server to say it's done.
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

    private DescribeWorkerDeploymentResponse await(String deployment, Predicate<DescribeWorkerDeploymentResponse> done) {
        var deadline = Instant.now().plus(PATIENCE);
        while (true) {
            var response = describeResponse(deployment);
            if (response.isPresent() && done.test(response.get())) return response.get();
            if (Instant.now().isAfter(deadline)) throw new IllegalStateException("deployment " + deployment + " not ready: " + response);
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
