package com.engineeringwithspringboot.cassandra.placement;

import org.junit.jupiter.api.Tag;

/** Episode 3 ❌: SimpleStrategy ignores racks; some profiles have both copies in r1 and are lost with it. */
@Tag("known-broken")
class SimpleStrategyProfilesTest extends ProfilesContractTest {

    @Override
    protected String strategy() {
        return "simple-strategy";
    }
}
