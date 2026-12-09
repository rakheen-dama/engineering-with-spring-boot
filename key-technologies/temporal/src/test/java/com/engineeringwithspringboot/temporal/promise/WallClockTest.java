package com.engineeringwithspringboot.temporal.promise;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class WallClockTest extends DeliveryPromiseContractTest {

    @Override
    String strategy() {
        return "wall-clock";
    }
}
