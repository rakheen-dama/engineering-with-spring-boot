package com.engineeringwithspringboot.uber.location.shard;

import java.util.List;

/** The same regions, and a search asks for every one its circle touches: usually one, near a border two or three. */
public class CellAndNeighbours extends HomeCell {

    public CellAndNeighbours(Regions regions, int shards) {
        super(regions, shards);
    }

    @Override
    public List<Slot> around(double lat, double lng, int radiusMetres) {
        return regions.touching(lat, lng, radiusMetres).stream().map(region -> slot(null, region)).toList();
    }
}
