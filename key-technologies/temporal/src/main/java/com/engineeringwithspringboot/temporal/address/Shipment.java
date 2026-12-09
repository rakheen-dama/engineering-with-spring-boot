package com.engineeringwithspringboot.temporal.address;

import io.temporal.workflow.QueryMethod;
import io.temporal.workflow.SignalMethod;

/**
 * Episode 6. What both shipment workflows share: the warehouse's signals and the address query.
 * They differ only in how a customer changes the address ({@link SignalledShipment}, {@link UpdatableShipment}).
 */
public interface Shipment {

    /** The warehouse has picked the parcel: from here on the address is fixed. */
    @SignalMethod
    void dispatched();

    @SignalMethod
    void delivered();

    @QueryMethod
    String address();
}
