package com.engineeringwithspringboot.realtimeupdates.ownership;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.stream.LongStream;
import org.junit.jupiter.api.Test;

/**
 * Scaling out is cheap: when a 4th instance joins 3, at most 35% of the rooms change owner (each
 * one is a connection cut and per-room state rebuilt). The fair share for the newcomer is 25%.
 *
 * <p>Asked of the placement itself, with fixed instance names and 10,000 rooms, so the answer is
 * the same on every run. {@link OwnershipContractTest} shows that a running system cuts exactly the
 * rooms the placement moves.
 */
abstract class PlacementContractTest {

    static final int ROOMS = 10_000;
    static final double MAX_MOVED = 0.35;

    private static final List<String> THREE = List.of("http://chat-1:8080", "http://chat-2:8080", "http://chat-3:8080");
    private static final List<String> FOUR = List.of("http://chat-1:8080", "http://chat-2:8080", "http://chat-3:8080", "http://chat-4:8080");

    protected abstract Placement placement();

    @Test
    void scalingOutMovesFewRooms() {
        var placement = placement();
        long moved = LongStream.rangeClosed(1, ROOMS)
                .filter(room -> !placement.ownerOf(room, THREE).equals(placement.ownerOf(room, FOUR))).count();
        long newcomers = LongStream.rangeClosed(1, ROOMS)
                .filter(room -> placement.ownerOf(room, FOUR).equals(FOUR.getLast())).count();
        System.out.printf("[%s] rooms that change owner, 3 -> 4: %d of %d (the 4th instance owns %d)%n",
                placement.getClass().getSimpleName(), moved, ROOMS, newcomers);

        assertThat(newcomers / (double) ROOMS).as("share of rooms the 4th instance takes").isGreaterThanOrEqualTo(0.15);
        assertThat(moved / (double) ROOMS).as("share of rooms that change owner (%d of %d)", moved, ROOMS)
                .isLessThanOrEqualTo(MAX_MOVED);
    }
}
