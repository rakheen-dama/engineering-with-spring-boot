package com.engineeringwithspringboot.cassandra.messages;

import com.datastax.oss.driver.api.core.uuid.Uuids;
import java.time.InstantSource;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Version-1 time UUIDs ({@code timeuuid}) read from a given clock. The time field counts 100 ns ticks; within one
 * millisecond a counter adds a tick per id, so ids from one generator never repeat and stay in order (past 10,000 in
 * one millisecond they spill into the next). The low 64 bits, clock sequence and node, are the driver's for this
 * JVM, which keeps them apart from other processes' ids. This is what the driver's {@link Uuids#timeBased()} does
 * with the system clock; reading the app's clock lets episode 1's test put 50 ids in one millisecond on purpose.
 */
public final class TimeUuids {

    /** From the UUID epoch (1582-10-15) to the Unix epoch, in milliseconds. */
    private static final long UUID_EPOCH_OFFSET_MILLIS = 12_219_292_800_000L;
    private static final long CLOCK_SEQUENCE_AND_NODE = Uuids.timeBased().getLeastSignificantBits();

    private final InstantSource clock;
    private final AtomicLong lastTick = new AtomicLong();

    public TimeUuids(InstantSource clock) {
        this.clock = clock;
    }

    public UUID next() {
        long millisecond = (clock.millis() + UUID_EPOCH_OFFSET_MILLIS) * 10_000;
        long tick = lastTick.updateAndGet(last -> Math.max(last + 1, millisecond));
        long timeLow = tick & 0xFFFF_FFFFL, timeMid = (tick >>> 32) & 0xFFFF, timeHigh = (tick >>> 48) & 0x0FFF;
        return new UUID(timeLow << 32 | timeMid << 16 | 0x1000 | timeHigh, CLOCK_SEQUENCE_AND_NODE);
    }
}
