package com.engineeringwithspringboot.consistenthashing.hotkeys;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class HotSaltedReadsTest extends HotReadsContractTest {

    @Override
    String strategy() {
        return "hot-salted";
    }
}
