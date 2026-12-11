package com.engineeringwithspringboot.consistenthashing.slots;

class SlotsExactBalanceTest extends ExactBalanceContractTest {

    @Override
    String strategy() {
        return "slots";
    }
}
