package com.engineeringwithspringboot.temporal.holds;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class HoldInActivityTest extends HoldContractTest {

    @Override
    String strategy() {
        return "hold-in-activity";
    }
}
