package com.engineeringwithspringboot.flink.scaling;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class HotKeyTest extends HotKeyContractTest {

    @Override
    protected String strategy() {
        return "hot-key";
    }
}
