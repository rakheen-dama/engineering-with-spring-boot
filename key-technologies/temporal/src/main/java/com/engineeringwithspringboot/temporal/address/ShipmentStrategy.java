package com.engineeringwithspringboot.temporal.address;

import com.engineeringwithspringboot.temporal.WorkerSpec;
import io.temporal.client.WorkflowClient;
import io.temporal.client.WorkflowOptions;
import io.temporal.client.WorkflowUpdateException;
import io.temporal.failure.TemporalFailure;
import io.temporal.worker.Worker;
import org.springframework.stereotype.Component;

/** One shipment workflow on its own task queue. Only {@link #changeAddress} differs between them. */
public abstract class ShipmentStrategy implements WorkerSpec {

    protected final WorkflowClient client;
    private final ShipmentActivitiesImpl activities;
    private final String key;
    private final Class<?> implementation;

    ShipmentStrategy(WorkflowClient client, ShipmentActivitiesImpl activities, String key, Class<?> implementation) {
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

    public abstract String ship(String orderId, String address);

    public abstract AddressChange changeAddress(String orderId, String address);

    public void dispatched(String orderId) {
        client.newUntypedWorkflowStub(workflowId(orderId)).signal("dispatched");
    }

    public void delivered(String orderId) {
        client.newUntypedWorkflowStub(workflowId(orderId)).signal("delivered");
    }

    public String workflowId(String orderId) {
        return key + "-" + orderId;
    }

    protected WorkflowOptions options(String orderId) {
        return WorkflowOptions.newBuilder().setWorkflowId(workflowId(orderId)).setTaskQueue(key).build();
    }

    @Component("signal-address")
    static class Signal extends ShipmentStrategy {
        Signal(WorkflowClient client, ShipmentActivitiesImpl activities) {
            super(client, activities, "signal-address", SignalledShipmentImpl.class);
        }

        @Override
        public String ship(String orderId, String address) {
            WorkflowClient.start(client.newWorkflowStub(SignalledShipment.class, options(orderId))::ship, orderId, address);
            return workflowId(orderId);
        }

        @Override
        public AddressChange changeAddress(String orderId, String address) {
            client.newWorkflowStub(SignalledShipment.class, workflowId(orderId)).changeAddress(address);
            return new AddressChange.Accepted(address); // all a signal can tell us is that Temporal stored it
        }
    }

    @Component("update-address")
    static class Update extends ShipmentStrategy {
        Update(WorkflowClient client, ShipmentActivitiesImpl activities) {
            super(client, activities, "update-address", UpdatableShipmentImpl.class);
        }

        @Override
        public String ship(String orderId, String address) {
            WorkflowClient.start(client.newWorkflowStub(UpdatableShipment.class, options(orderId))::ship, orderId, address);
            return workflowId(orderId);
        }

        @Override
        public AddressChange changeAddress(String orderId, String address) {
            try {
                return new AddressChange.Accepted(client.newWorkflowStub(UpdatableShipment.class, workflowId(orderId)).changeAddress(address));
            } catch (WorkflowUpdateException e) {
                return new AddressChange.Rejected(rootMessage(e));
            }
        }

        /** The validator's own words: the root is an ApplicationFailure wrapping the exception it threw. */
        private static String rootMessage(Throwable e) {
            while (e.getCause() != null) e = e.getCause();
            return e instanceof TemporalFailure failure ? failure.getOriginalMessage() : e.getMessage();
        }
    }
}
