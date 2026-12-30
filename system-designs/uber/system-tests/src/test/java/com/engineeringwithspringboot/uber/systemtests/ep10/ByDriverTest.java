package com.engineeringwithspringboot.uber.systemtests.ep10;

import org.junit.jupiter.api.Tag;

/** ❌ Every search asks every shard. */
@Tag("known-broken")
class ByDriverTest extends ShardingContract {

    @Override
    String sharding() {
        return "by-driver";
    }
}
