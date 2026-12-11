package com.engineeringwithspringboot.consistenthashing.vnodes;

class RingVnodesBalanceTest extends BalanceContractTest {

    @Override
    String strategy() {
        return "ring-vnodes";
    }
}
