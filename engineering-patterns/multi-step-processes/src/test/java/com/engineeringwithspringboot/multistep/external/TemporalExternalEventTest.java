package com.engineeringwithspringboot.multistep.external;

/** Episode 7: the pick is a signal, the deadline a durable timer. Any instance can send the signal. */
class TemporalExternalEventTest extends ExternalEventContractTest {

    @Override
    protected String strategy() {
        return "temporal";
    }
}
