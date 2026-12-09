package com.engineeringwithspringboot.temporal.deploys;

import io.temporal.client.WorkflowClient;
import io.temporal.worker.WorkerFactory;
import io.temporal.worker.WorkerOptions;

/**
 * ❌ A rolling deploy of an unversioned task queue: release 2's workers replace release 1's.
 * Workflows still in flight get their next task on release 2's code, replay a history release 1
 * wrote, and fail on the first step that differs.
 */
class RollingRelease extends Release {

    private WorkerFactory current;

    RollingRelease(WorkflowClient client, FulfilmentActivitiesImpl activities, String name) {
        super(client, activities, name);
    }

    @Override
    public void launch() {
        current = startProcess(FulfilmentV1.class, WorkerOptions.getDefaultInstance());
    }

    @Override
    public void deploy() {
        stopProcess(current);
        current = startProcess(FulfilmentV2.class, WorkerOptions.getDefaultInstance());
    }
}
