package com.engineeringwithspringboot.postgres.dm;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class AutocommitTest extends DmThreadsContractTest {

    @Override
    protected String strategy() {
        return "autocommit";
    }
}
