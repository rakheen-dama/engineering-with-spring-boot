package com.engineeringwithspringboot.uber.systemtests.ep03;

/** Positions in memory, overwritten in place. */
class RedisGeoTest extends NearbyContract {

    @Override
    String store() {
        return "redis-geo";
    }
}
