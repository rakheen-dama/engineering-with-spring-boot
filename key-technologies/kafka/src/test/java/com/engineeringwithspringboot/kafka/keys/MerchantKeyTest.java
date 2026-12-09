package com.engineeringwithspringboot.kafka.keys;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class MerchantKeyTest extends KeyChoiceContractTest {

    @Override
    protected String strategy() {
        return "merchant-key";
    }
}
