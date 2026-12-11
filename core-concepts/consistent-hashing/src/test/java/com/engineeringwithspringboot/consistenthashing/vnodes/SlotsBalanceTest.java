package com.engineeringwithspringboot.consistenthashing.vnodes;

class SlotsBalanceTest extends BalanceContractTest {

    @Override
    String strategy() {
        return "slots";
    }
}
