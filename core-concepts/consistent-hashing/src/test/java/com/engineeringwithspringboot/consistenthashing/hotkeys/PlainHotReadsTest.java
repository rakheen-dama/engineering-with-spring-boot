package com.engineeringwithspringboot.consistenthashing.hotkeys;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class PlainHotReadsTest extends HotReadsContractTest {

    @Override
    String strategy() {
        return "plain";
    }
}
