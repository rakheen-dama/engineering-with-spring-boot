package com.engineeringwithspringboot.temporal.payments;

class ChargeIdempotentTest extends ChargeContractTest {

    @Override
    String strategy() {
        return "charge-idempotent";
    }
}
