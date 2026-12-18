package com.engineeringwithspringboot.showcase.youtube.video.positions;

import java.time.Instant;

/**
 * Where somebody was, in seconds, and which report said so. Of two reports the one with the larger viewing counts, and
 * within a viewing the one with the larger order (contracts/positions.md).
 */
record Position(long viewing, long order, double seconds, Instant reportedAt) {

    private static final double TOO_EARLY = 3;
    private static final double TOO_LATE = 5;

    boolean isNewerThan(Position other) {
        return viewing != other.viewing ? viewing > other.viewing : order > other.order;
    }

    /** Where to start: here, or at the beginning if it had hardly begun or was as good as over. */
    static double startAt(double seconds, double length) {
        return seconds >= TOO_EARLY && seconds <= length - TOO_LATE ? seconds : 0;
    }
}
