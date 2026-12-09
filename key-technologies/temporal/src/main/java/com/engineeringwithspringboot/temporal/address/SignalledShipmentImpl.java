package com.engineeringwithspringboot.temporal.address;

import io.temporal.activity.ActivityOptions;
import io.temporal.workflow.Workflow;
import io.temporal.workflow.WorkflowInit;
import java.time.Duration;

/**
 * ❌ A late change can only be ignored: by the time the workflow sees the signal the parcel has
 * gone, and the customer was already told "accepted". The signal stays in the history anyway.
 */
public class SignalledShipmentImpl implements SignalledShipment {

    private final ShipmentActivities activities = Workflow.newActivityStub(ShipmentActivities.class,
            ActivityOptions.newBuilder().setStartToCloseTimeout(Duration.ofSeconds(5)).build());

    private String address;
    private boolean dispatched;
    private boolean delivered;

    /**
     * Runs before any signal or update handler. A change sent right after the start can reach its
     * handler before the first line of {@link #ship}, so the starting address is set here, not there.
     */
    @WorkflowInit
    public SignalledShipmentImpl(String orderId, String address) {
        this.address = address;
    }

    @Override
    public void ship(String orderId, String address) {
        Workflow.await(() -> dispatched);
        activities.ship(orderId, this.address);
        Workflow.await(() -> delivered);
    }

    @Override
    public void changeAddress(String address) {
        if (!dispatched) this.address = address;
    }

    @Override
    public void dispatched() {
        dispatched = true;
    }

    @Override
    public void delivered() {
        delivered = true;
    }

    @Override
    public String address() {
        return address;
    }
}
