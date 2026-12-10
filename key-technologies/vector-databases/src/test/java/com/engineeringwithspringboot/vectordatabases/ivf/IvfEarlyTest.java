package com.engineeringwithspringboot.vectordatabases.ivf;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class IvfEarlyTest extends IvfContractTest {

    @Override
    protected String strategy() {
        return "ivf-early";
    }
}
