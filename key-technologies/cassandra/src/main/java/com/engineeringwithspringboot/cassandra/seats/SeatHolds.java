package com.engineeringwithspringboot.cassandra.seats;

import java.util.OptionalLong;

/**
 * Episode 6: a buyer asks to hold a seat while they pay. Exactly one buyer may get it, however many ask at once:
 * a check-then-act on one row, which Cassandra's plain writes can't do (an INSERT is an upsert, and the latest
 * write timestamp wins).
 */
public interface SeatHolds {

    /** True if this buyer now holds the seat (also when they already did); false if someone else does. */
    boolean hold(long eventId, String seat, long buyer);

    OptionalLong holder(long eventId, String seat);
}
