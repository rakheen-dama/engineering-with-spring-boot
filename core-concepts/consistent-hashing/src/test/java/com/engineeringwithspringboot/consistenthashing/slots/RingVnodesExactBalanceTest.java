package com.engineeringwithspringboot.consistenthashing.slots;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class RingVnodesExactBalanceTest extends ExactBalanceContractTest {

    @Override
    String strategy() {
        return "ring-vnodes";
    }
}
