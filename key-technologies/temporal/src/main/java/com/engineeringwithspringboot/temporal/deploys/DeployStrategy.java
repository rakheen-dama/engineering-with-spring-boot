package com.engineeringwithspringboot.temporal.deploys;

import io.temporal.client.WorkflowClient;
import org.springframework.stereotype.Component;

/** How a new release of workflow code reaches the workers. */
public interface DeployStrategy {

    /** A fresh service with its own task queue (and deployment), not yet launched. */
    Release open(String name);

    @Component("rolling-deploy")
    class Rolling implements DeployStrategy {
        private final WorkflowClient client;
        private final FulfilmentActivitiesImpl activities;

        Rolling(WorkflowClient client, FulfilmentActivitiesImpl activities) {
            this.client = client;
            this.activities = activities;
        }

        @Override
        public Release open(String name) {
            return new RollingRelease(client, activities, "rolling-" + name);
        }
    }

    @Component("pinned-deploy")
    class Pinned implements DeployStrategy {
        private final WorkflowClient client;
        private final FulfilmentActivitiesImpl activities;
        private final Deployments deployments;

        Pinned(WorkflowClient client, FulfilmentActivitiesImpl activities, Deployments deployments) {
            this.client = client;
            this.activities = activities;
            this.deployments = deployments;
        }

        @Override
        public Release open(String name) {
            return new PinnedRelease(client, activities, "pinned-" + name, deployments);
        }
    }
}
