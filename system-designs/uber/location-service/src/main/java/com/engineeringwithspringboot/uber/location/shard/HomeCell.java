package com.engineeringwithspringboot.uber.location.shard;

import java.util.List;

/**
 * ❌ Hash the region: neighbours are together, and a search asks one shard. But a rider at the edge of a region is told
 * of nobody across the street.
 */
public class HomeCell implements Sharding {

    final Regions regions;
    private final int shards;

    public HomeCell(Regions regions, int shards) {
        this.regions = regions;
        this.shards = shards;
    }

    @Override
    public String region(double lat, double lng) {
        return regions.of(lat, lng);
    }

    @Override
    public Slot slot(String driverId, String region) {
        return new Slot(Sharding.hash(region, shards), region);
    }

    @Override
    public List<Slot> around(double lat, double lng, int radiusMetres) {
        return List.of(slot(null, region(lat, lng)));
    }
}
