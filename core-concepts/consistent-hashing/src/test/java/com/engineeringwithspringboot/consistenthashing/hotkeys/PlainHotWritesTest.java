package com.engineeringwithspringboot.consistenthashing.hotkeys;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class PlainHotWritesTest extends HotWritesContractTest {

    @Override
    String strategy() {
        return "plain";
    }
}
