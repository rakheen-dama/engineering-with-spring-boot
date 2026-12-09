package com.engineeringwithspringboot.temporal.deploys;

import io.temporal.client.WorkflowClient;
import io.temporal.common.VersioningBehavior;
import io.temporal.common.WorkerDeploymentVersion;
import io.temporal.worker.WorkerDeploymentOptions;
import io.temporal.worker.WorkerOptions;

/**
 * A Worker Deployment. Each release's workers say which version they run, and every workflow is
 * pinned to the version it started on. Deploying starts release 2 next to release 1 and makes it
 * current: new workflows go to release 2, open ones stay on release 1 until they finish. Release
 * 1's workers can stop once Temporal reports the version DRAINED.
 */
public class PinnedRelease extends Release {

    private final Deployments deployments;

    PinnedRelease(WorkflowClient client, FulfilmentActivitiesImpl activities, String name, Deployments deployments) {
        super(client, activities, name);
        this.deployments = deployments;
    }

    public String deploymentName() {
        return "shipping-" + name;
    }

    @Override
    public void launch() {
        startProcess(FulfilmentV1.class, versioned("v1"));
        deployments.makeCurrent(deploymentName(), "v1");
    }

    @Override
    public void deploy() {
        startProcess(FulfilmentV2.class, versioned("v2"));
        deployments.makeCurrent(deploymentName(), "v2");
    }

    private WorkerOptions versioned(String buildId) {
        return WorkerOptions.newBuilder()
                .setDeploymentOptions(WorkerDeploymentOptions.newBuilder()
                        .setUseVersioning(true)
                        .setVersion(new WorkerDeploymentVersion(deploymentName(), buildId))
                        .setDefaultVersioningBehavior(VersioningBehavior.PINNED)
                        .build())
                .build();
    }
}
