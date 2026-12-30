package com.engineeringwithspringboot.uber.systemtests.ep10;

import org.junit.jupiter.api.Tag;

/** ❌ Nobody beyond the border exists. */
@Tag("known-broken")
class HomeCellTest extends ShardingContract {

    @Override
    String sharding() {
        return "home-cell";
    }
}
