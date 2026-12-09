package com.engineeringwithspringboot.kafka.groups;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class SharedGroupTest extends GroupLayoutContractTest {

    @Override
    protected String strategy() {
        return "shared-group";
    }
}
