package com.engineeringwithspringboot.cdc.reservations;

import java.time.Duration;

/** Episode 8: a reservation holds stock for a while; when it expires, the stock must come back. */
public interface ReservationExpiry {

    long reserve(String sku, int qty, Duration hold);

    /** The process restarts: whatever it kept only in memory is gone. */
    void restart();

    /** One round of background work, for strategies that have one. Tests call it directly. */
    default void tick() {
    }
}
