package com.engineeringwithspringboot.consistenthashing.vnodes;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class RingBalanceTest extends BalanceContractTest {

    @Override
    String strategy() {
        return "ring";
    }
}
