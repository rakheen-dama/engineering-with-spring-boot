package com.engineeringwithspringboot.realtimeupdates.ownership;

import java.util.List;
import java.util.TreeMap;

/**
 * Episode 7. Consistent hashing: each instance is placed on a ring of 2^64 positions at
 * {@code realtime.ring-vnodes} pseudo-random points; a room belongs to the first instance point
 * at or after the room's own position (wrapping around).
 *
 * <p>Why it works: adding an instance only takes over the arcs just before its own points, so
 * going from N to N+1 instances moves about 1/(N+1) of the rooms (25% for 3 → 4), and every other
 * room keeps its owner. Many points per instance keep the arcs, and so the load, even.
 */
class RingPlacement implements Placement {

    private record Ring(List<String> members, TreeMap<Long, String> points) {
    }

    private final int vnodes;
    private volatile Ring ring = new Ring(List.of(), new TreeMap<>());

    RingPlacement(int vnodes) {
        this.vnodes = vnodes;
    }

    @Override
    public String ownerOf(long roomId, List<String> members) {
        var points = ringFor(members).points();
        var at = points.ceilingEntry(Placement.hash("room:" + roomId));
        return (at != null ? at : points.firstEntry()).getValue();
    }

    private Ring ringFor(List<String> members) {
        var current = ring;
        if (current.members().equals(members)) return current;
        var points = new TreeMap<Long, String>();
        for (var member : members) {
            for (int i = 0; i < vnodes; i++) points.put(Placement.hash(member + "#" + i), member);
        }
        var built = new Ring(members, points);
        ring = built;
        return built;
    }
}
