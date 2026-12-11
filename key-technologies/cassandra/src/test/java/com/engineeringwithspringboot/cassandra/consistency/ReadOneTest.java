package com.engineeringwithspringboot.cassandra.consistency;

import org.junit.jupiter.api.Tag;

/** Episode 5 ❌: ONE reads compare nothing; cassandra-3 serves its stale copy and keeps it. */
@Tag("known-broken")
class ReadOneTest extends ReadRepairContractTest {

    @Override
    protected String strategy() {
        return "read-one";
    }
}
