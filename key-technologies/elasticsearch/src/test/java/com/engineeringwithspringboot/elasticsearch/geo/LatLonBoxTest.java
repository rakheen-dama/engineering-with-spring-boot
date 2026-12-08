package com.engineeringwithspringboot.elasticsearch.geo;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class LatLonBoxTest extends NearbySearchContractTest {

    @Override
    protected String strategy() {
        return "lat-lon-box";
    }
}
