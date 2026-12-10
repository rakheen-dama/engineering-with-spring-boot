package com.engineeringwithspringboot.cdc.shipping;

class OutboxEmailsTest extends ShipmentEmailContract {

    @Override
    protected String strategy() {
        return "outbox";
    }
}
