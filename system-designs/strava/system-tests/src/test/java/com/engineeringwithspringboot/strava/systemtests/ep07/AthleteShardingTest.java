package com.engineeringwithspringboot.strava.systemtests.ep07;

/** Athletes are spread over the shards, and their uploads with them, on any day. */
class AthleteShardingTest extends ShardKeyContract {

    @Override
    String sharding() {
        return "athlete";
    }
}
