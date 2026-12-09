package com.engineeringwithspringboot.temporal.payments;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class ChargeNaiveTest extends ChargeContractTest {

    @Override
    String strategy() {
        return "charge-naive";
    }
}
