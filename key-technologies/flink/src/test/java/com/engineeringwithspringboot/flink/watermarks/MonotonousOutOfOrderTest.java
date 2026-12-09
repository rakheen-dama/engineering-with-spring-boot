package com.engineeringwithspringboot.flink.watermarks;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class MonotonousOutOfOrderTest extends OutOfOrderContractTest {

    @Override
    protected String strategy() {
        return "monotonous";
    }
}
