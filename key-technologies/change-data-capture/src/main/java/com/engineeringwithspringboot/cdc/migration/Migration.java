package com.engineeringwithspringboot.cdc.migration;

/**
 * Episode 5: move the product catalog from the shop database onto a new server ({@code shop_v2}) while the
 * application keeps writing to the old one. Once the new copy has caught up, reads (then writes) can move over.
 */
public interface Migration {

    /** Starts copying; returns once every write made from now on is certain to be copied. */
    void start();

    /** Tears the copy down (connectors, slot, publication) and empties shop_v2, ready for another run. */
    void reset();
}
