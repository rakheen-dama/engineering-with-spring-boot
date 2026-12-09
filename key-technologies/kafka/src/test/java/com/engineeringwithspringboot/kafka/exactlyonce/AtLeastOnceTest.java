package com.engineeringwithspringboot.kafka.exactlyonce;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class AtLeastOnceTest extends ExactlyOnceContractTest {

    @Override
    protected String strategy() {
        return "at-least-once";
    }
}
