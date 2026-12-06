package com.engineeringwithspringboot.multistep.external;

/** Episode 10: the pick is a durable message (send/recv); the deadline survives restarts. */
class DbosExternalEventTest extends ExternalEventContractTest {

    @Override
    protected String strategy() {
        return "dbos";
    }
}
