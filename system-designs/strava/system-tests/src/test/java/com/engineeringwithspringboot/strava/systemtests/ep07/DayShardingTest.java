package com.engineeringwithspringboot.strava.systemtests.ep07;

import org.junit.jupiter.api.Tag;

/** ❌ Everything that is uploaded today goes to today's shard; the other three wait for their day. */
@Tag("known-broken")
class DayShardingTest extends ShardKeyContract {

    @Override
    String sharding() {
        return "day";
    }
}
