package com.engineeringwithspringboot.consistenthashing.hotkeys;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class HotReplicasWritesTest extends HotWritesContractTest {

    @Override
    String strategy() {
        return "hot-replicas";
    }
}
