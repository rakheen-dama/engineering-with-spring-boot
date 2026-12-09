package com.engineeringwithspringboot.temporal.promise;

import io.temporal.client.WorkflowClient;
import org.springframework.stereotype.Component;

final class PromiseStrategies {

    private PromiseStrategies() {
    }

    @Component("wall-clock")
    static class WallClock extends PromiseStrategy {
        WallClock(WorkflowClient client, PromiseActivitiesImpl activities) {
            super(client, activities, "wall-clock", WallClockPromise.class);
        }
    }

    @Component("workflow-clock")
    static class WorkflowClock extends PromiseStrategy {
        WorkflowClock(WorkflowClient client, PromiseActivitiesImpl activities) {
            super(client, activities, "workflow-clock", WorkflowClockPromise.class);
        }
    }
}
