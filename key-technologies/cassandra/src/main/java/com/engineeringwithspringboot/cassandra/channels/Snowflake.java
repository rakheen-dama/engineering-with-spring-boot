package com.engineeringwithspringboot.cassandra.channels;

import java.time.Instant;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Discord's message ids: a 64-bit number with the milliseconds since Discord's epoch (2015-01-01) in the top bits
 * and a 22-bit counter below, so ids sort by time and two in one millisecond still differ. (Discord splits the low
 * bits into worker, process and increment; one counter is enough for one app.) Also gives the 10-day bucket.
 */
public final class Snowflake {

    public static final Instant EPOCH = Instant.parse("2015-01-01T00:00:00Z");
    static final long BUCKET_MILLIS = 10L * 24 * 60 * 60 * 1000;
    private static final int SEQUENCE_BITS = 22;
    private static final AtomicLong SEQUENCE = new AtomicLong();

    public static long at(Instant time) {
        long millis = time.toEpochMilli() - EPOCH.toEpochMilli();
        return millis << SEQUENCE_BITS | (SEQUENCE.getAndIncrement() & ((1L << SEQUENCE_BITS) - 1));
    }

    public static Instant time(long id) {
        return EPOCH.plusMillis(id >>> SEQUENCE_BITS);
    }

    /** The 10-day bucket a message (or a channel, by its creation) falls in, counted from the epoch. */
    public static int bucket(long id) {
        return (int) ((id >>> SEQUENCE_BITS) / BUCKET_MILLIS);
    }

    public static int bucket(Instant time) {
        return (int) ((time.toEpochMilli() - EPOCH.toEpochMilli()) / BUCKET_MILLIS);
    }

    private Snowflake() {
    }
}
