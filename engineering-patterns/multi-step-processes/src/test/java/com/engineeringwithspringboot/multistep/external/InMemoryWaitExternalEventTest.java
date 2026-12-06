package com.engineeringwithspringboot.multistep.external;

import org.junit.jupiter.api.Tag;

/** Episode 5: the wait lives in one instance's memory, so a pick on another instance is lost. Expected to fail. */
@Tag("known-broken")
class InMemoryWaitExternalEventTest extends ExternalEventContractTest {

    @Override
    protected String strategy() {
        return "in-memory-wait";
    }
}
