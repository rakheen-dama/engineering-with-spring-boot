package com.engineeringwithspringboot.realtimeupdates.ownership;

/** Episode 7: consistent hashing; 3 -> 4 instances moves about a quarter of the rooms. */
class RingPlacementTest extends PlacementContractTest {

    @Override
    protected Placement placement() {
        return new RingPlacement(100); // realtime.ring-vnodes
    }
}
