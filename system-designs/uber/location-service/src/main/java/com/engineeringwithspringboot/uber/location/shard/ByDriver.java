package com.engineeringwithspringboot.uber.location.shard;

import java.util.List;
import java.util.stream.IntStream;

/**
 * ❌ Hash the driver: perfectly even, and it says nothing about where anybody is. The drivers around a place are on all
 * shards, so every search asks every shard, and a new shard makes each search dearer.
 */
public class ByDriver implements Sharding {

    private static final String EVERYWHERE = "all";

    private final int shards;

    public ByDriver(int shards) {
        this.shards = shards;
    }

    @Override
    public String region(double lat, double lng) {
        return EVERYWHERE;
    }

    @Override
    public Slot slot(String driverId, String region) {
        return new Slot(Sharding.hash(driverId, shards), region);
    }

    @Override
    public List<Slot> around(double lat, double lng, int radiusMetres) {
        return IntStream.range(0, shards).mapToObj(shard -> new Slot(shard, EVERYWHERE)).toList();
    }
}
