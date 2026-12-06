package com.engineeringwithspringboot.contention.seats;

/**
 * Episode 4: book {@code size} adjacent seats in one row. Bean name = strategy key.
 *
 * <p>"Find N adjacent free seats" is decided in Java, between the read and the
 * write, so it can't be a single conditional UPDATE.
 */
public interface BlockBookingStrategy {

    BlockResult bookBlock(long eventId, int size, String userId);
}
