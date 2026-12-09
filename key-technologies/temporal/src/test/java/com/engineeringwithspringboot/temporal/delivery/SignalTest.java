package com.engineeringwithspringboot.temporal.delivery;

class SignalTest extends DeliveryContractTest {

    @Override
    String strategy() {
        return "signal";
    }
}
