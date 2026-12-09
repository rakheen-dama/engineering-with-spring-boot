package com.engineeringwithspringboot.kafka.durability;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class AcksOneTest extends AcksContractTest {

    @Override
    protected String strategy() {
        return "acks-1";
    }
}
