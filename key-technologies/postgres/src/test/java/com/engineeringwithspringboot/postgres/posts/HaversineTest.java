package com.engineeringwithspringboot.postgres.posts;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class HaversineTest extends NearbyPostsContractTest {

    @Override
    protected String strategy() {
        return "haversine";
    }
}
