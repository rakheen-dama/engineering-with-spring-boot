package com.engineeringwithspringboot.contention.holds;

import java.time.Duration;

/**
 * Episode 7: hold a seat while the buyer pays, then confirm.
 *
 * <p>A database lock only lives as long as its transaction - you can't keep one
 * open for a ten-minute checkout. So the hold becomes <em>data</em>: who holds it
 * and until when. Bean name = strategy key.
 */
public interface SeatHoldStrategy {

    /** True if {@code userId} now holds the seat (or already did). */
    boolean hold(long seatId, String userId, Duration ttl);

    /** True if the seat was sold to {@code userId}; requires a live hold by that user. */
    boolean confirm(long seatId, String userId);
}
