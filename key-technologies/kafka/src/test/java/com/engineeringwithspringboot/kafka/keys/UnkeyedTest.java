package com.engineeringwithspringboot.kafka.keys;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class UnkeyedTest extends KeyChoiceContractTest {

    @Override
    protected String strategy() {
        return "unkeyed";
    }
}
