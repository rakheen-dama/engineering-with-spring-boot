package com.engineeringwithspringboot.elasticsearch.geo;

class GeoPointDistanceTest extends NearbySearchContractTest {

    @Override
    protected String strategy() {
        return "geo-point";
    }
}
