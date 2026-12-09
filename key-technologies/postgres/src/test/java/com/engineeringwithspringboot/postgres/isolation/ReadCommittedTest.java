package com.engineeringwithspringboot.postgres.isolation;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class ReadCommittedTest extends IsolationContractTest {

    @Override
    protected String strategy() {
        return "read-committed";
    }
}
