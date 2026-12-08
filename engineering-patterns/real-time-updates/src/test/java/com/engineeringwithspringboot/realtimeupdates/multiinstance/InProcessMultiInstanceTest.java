package com.engineeringwithspringboot.realtimeupdates.multiinstance;

import org.junit.jupiter.api.Tag;

/** Episode 6: the in-process fan-out only reaches clients in the same JVM; B's clients hear nothing. Expected to FAIL. */
@Tag("known-broken")
class InProcessMultiInstanceTest extends MultiInstanceContractTest {

    @Override
    protected String fanout() {
        return "in-process";
    }
}
