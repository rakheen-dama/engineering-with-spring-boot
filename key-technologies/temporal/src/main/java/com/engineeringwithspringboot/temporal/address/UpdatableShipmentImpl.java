package com.engineeringwithspringboot.temporal.address;

import io.temporal.activity.ActivityOptions;
import io.temporal.workflow.Workflow;
import io.temporal.workflow.WorkflowInit;
import java.time.Duration;

/** The validator refuses a change after dispatch, and the caller hears why. */
public class UpdatableShipmentImpl implements UpdatableShipment {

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
    public UpdatableShipmentImpl(String orderId, String address) {
        this.address = address;
    }

    @Override
    public void ship(String orderId, String address) {
        Workflow.await(() -> dispatched);
        activities.ship(orderId, this.address);
        Workflow.await(() -> delivered);
    }

    @Override
    public void validateChangeAddress(String address) {
        if (dispatched) throw new IllegalStateException("already dispatched to " + this.address);
        if (address == null || address.isBlank()) throw new IllegalArgumentException("address is empty");
    }

    @Override
    public String changeAddress(String address) {
        this.address = address;
        return address;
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
