package com.engineeringwithspringboot.flink.watermarks;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class BoundedStragglerTest extends StragglerContractTest {

    @Override
    protected String strategy() {
        return "bounded";
    }
}
