package com.engineeringwithspringboot.cassandra.consistency;

import org.junit.jupiter.api.Tag;

/** Episode 4 ❌: ONE + ONE doesn't overlap: read through cassandra-3, the name is the old one. */
@Tag("known-broken")
class OneTest extends TunableConsistencyContractTest {

    @Override
    protected String strategy() {
        return "one";
    }
}
