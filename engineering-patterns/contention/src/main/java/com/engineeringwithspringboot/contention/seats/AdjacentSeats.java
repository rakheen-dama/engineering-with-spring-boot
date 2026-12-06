package com.engineeringwithspringboot.contention.seats;

import java.util.ArrayList;
import java.util.List;

/** The application-side decision that a WHERE clause can't express. */
final class AdjacentSeats {

    private AdjacentSeats() {
    }

    /** First run of {@code size} consecutive seats in one row. {@code open} must be sorted by row, then number. */
    static List<SeatRef> findFirst(List<SeatRef> open, int size) {
        var run = new ArrayList<SeatRef>(size);
        for (var seat : open) {
            if (!run.isEmpty()) {
                var last = run.getLast();
                boolean continuesRun = last.row().equals(seat.row()) && last.number() + 1 == seat.number();
                if (!continuesRun) {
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
