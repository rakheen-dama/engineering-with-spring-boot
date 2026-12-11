package com.engineeringwithspringboot.consistenthashing.hotkeys;

class HotSaltedWritesTest extends HotWritesContractTest {

    @Override
    String strategy() {
        return "hot-salted";
    }
}
