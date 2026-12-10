package com.engineeringwithspringboot.cdc.shipping;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class RowTriggerTest extends ShipmentEmailContract {

    @Override
    protected String strategy() {
        return "row-trigger";
    }
}
