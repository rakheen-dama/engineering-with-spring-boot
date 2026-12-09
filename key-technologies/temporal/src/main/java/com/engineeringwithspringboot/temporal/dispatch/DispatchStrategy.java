package com.engineeringwithspringboot.temporal.dispatch;

import com.engineeringwithspringboot.temporal.WorkerSpec;
import io.temporal.client.WorkflowClient;
import io.temporal.client.WorkflowNotFoundException;
import io.temporal.client.WorkflowOptions;
import io.temporal.client.WorkflowUpdateException;
import io.temporal.worker.Worker;
import org.springframework.stereotype.Component;

/** Where a ride request's state lives: its own workflow, or a city-wide one. */
public abstract class DispatchStrategy implements WorkerSpec {

    protected final WorkflowClient client;
    private final DispatchActivitiesImpl activities;
    private final String key;
    private final Class<?> implementation;

    DispatchStrategy(WorkflowClient client, DispatchActivitiesImpl activities, String key, Class<?> implementation) {
        this.client = client;
        this.activities = activities;
        this.key = key;
        this.implementation = implementation;
    }

    @Override
    public String taskQueue() {
        return key;
    }

    @Override
    public void register(Worker worker) {
        worker.registerWorkflowImplementationTypes(implementation);
        worker.registerActivitiesImplementations(activities);
    }

    /** @return the id of the workflow that holds this ride's state */
    public abstract String request(RideRequest ride);

    /** The workflow that owns the ride with this id. */
    public abstract String workflowId(String city, String rideId);

    /** @return false if the offer isn't open: the workflow's validator refused it, or the ride is already settled */
    public boolean respond(String city, DriverAnswer answer) {
        try {
            client.newUntypedWorkflowStub(workflowId(city, answer.rideId())).update("respond", Void.class, answer);
            return true;
        } catch (WorkflowUpdateException | WorkflowNotFoundException e) {
            return false;
        }
    }

    protected WorkflowOptions options(String workflowId) {
        return WorkflowOptions.newBuilder().setWorkflowId(workflowId).setTaskQueue(key).build();
    }

    @Component("ride-per-workflow")
    static class PerRide extends DispatchStrategy {
        PerRide(WorkflowClient client, DispatchActivitiesImpl activities) {
            super(client, activities, "ride-per-workflow", RideWorkflowImpl.class);
        }

        @Override
        public String request(RideRequest ride) {
            var workflowId = workflowId(ride.city(), ride.rideId());
            WorkflowClient.start(client.newWorkflowStub(RideWorkflow.class, options(workflowId))::dispatch, ride);
            return workflowId;
        }

        @Override
        public String workflowId(String city, String rideId) {
            return "ride-" + rideId;
        }
    }

    @Component("dispatcher-singleton")
    static class Singleton extends DispatchStrategy {
        Singleton(WorkflowClient client, DispatchActivitiesImpl activities) {
            super(client, activities, "dispatcher-singleton", DispatcherWorkflowImpl.class);
        }

        /** Signal-with-start: starts the city's dispatcher if it isn't running, then signals it. */
        @Override
        public String request(RideRequest ride) {
            var workflowId = workflowId(ride.city(), ride.rideId());
            var dispatcher = client.newWorkflowStub(DispatcherWorkflow.class, options(workflowId));
            var batch = client.newSignalWithStartRequest();
            batch.add(dispatcher::run, ride.city());
            batch.add(dispatcher::requestRide, ride);
            client.signalWithStart(batch);
            return workflowId;
        }

        @Override
        public String workflowId(String city, String rideId) {
            return "dispatcher-" + city;
        }
    }
}
