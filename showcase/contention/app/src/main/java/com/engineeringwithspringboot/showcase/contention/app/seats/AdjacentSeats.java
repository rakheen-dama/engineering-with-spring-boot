package com.engineeringwithspringboot.showcase.contention.app.seats;

import java.util.ArrayList;
import java.util.List;

/** The decision a WHERE clause can't make: which seats are next to each other. */
final class AdjacentSeats {

    private AdjacentSeats() {
    }

    /** The first {@code size} seats in a row, nearest the front. {@code open} is sorted by row, then number. */
    static List<Seat> findFirst(List<Seat> open, int size) {
        var run = new ArrayList<Seat>(size);
        for (var seat : open) {
            if (!run.isEmpty()) {
                var last = run.getLast();
                if (last.rowIndex() != seat.rowIndex() || last.number() + 1 != seat.number()) {
                    run.clear();
                }
            }
            run.add(seat);
            if (run.size() == size) {
                return List.copyOf(run);
            }
        }
        return List.of();
    }
}
