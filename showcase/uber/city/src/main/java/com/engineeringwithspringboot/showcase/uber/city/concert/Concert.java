package com.engineeringwithspringboot.showcase.uber.city.concert;

import com.engineeringwithspringboot.showcase.uber.city.concert.Concerts.Standing;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.EnumMap;
import java.util.Map;

/** How a concert's riders are doing: counts, and two moments. */
final class Concert {

    /** How it ended for one of them. */
    enum End { MATCHED, NOBODY, FAILED }

    private final int riders;
    private final Map<End, Integer> ends = new EnumMap<>(End.class);
    private int requested;
    private Instant startedAt;
    private Instant settledAt;

    Concert(int riders) {
        this.riders = riders;
    }

    synchronized void started() {
        startedAt = now();
    }

    synchronized void requested() {
        requested++;
    }

    synchronized void settled(End end) {
        ends.merge(end, 1, Integer::sum);
        if (ends.values().stream().mapToInt(Integer::intValue).sum() == riders) {
            settledAt = now();
        }
    }

    synchronized boolean over() {
        return settledAt != null;
    }

    synchronized Standing standing() {
        return new Standing(riders, requested, ends.getOrDefault(End.MATCHED, 0), ends.getOrDefault(End.NOBODY, 0),
                ends.getOrDefault(End.FAILED, 0), startedAt, settledAt);
    }

    private static Instant now() {
        return Instant.now().truncatedTo(ChronoUnit.MILLIS);
    }
}
