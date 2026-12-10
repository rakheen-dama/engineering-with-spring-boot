package com.engineeringwithspringboot.cdc.shipping;

/** Episode 6: send the customer one email when their order ships. Each strategy is its own consumer group. */
public interface ShipmentEmails {

    /** Strategy name, also its consumer group and its rows in email_queue. */
    String name();

    /** The change topic it consumes. */
    String topic();
}
