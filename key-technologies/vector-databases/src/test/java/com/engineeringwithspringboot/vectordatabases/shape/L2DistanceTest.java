package com.engineeringwithspringboot.vectordatabases.shape;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class L2DistanceTest extends ShapeContractTest {

    @Override
    protected String strategy() {
        return "l2-distance";
    }
}
