package com.engineeringwithspringboot.vectordatabases.drift;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class IvfInPlaceTest extends DriftContractTest {

    @Override
    protected String strategy() {
        return "ivf-in-place";
    }
}
