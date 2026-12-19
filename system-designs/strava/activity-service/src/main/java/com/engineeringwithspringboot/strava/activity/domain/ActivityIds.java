package com.engineeringwithspringboot.strava.activity.domain;

import java.security.SecureRandom;
import java.time.Instant;
import java.util.UUID;

/** Activity ids are UUIDv7 (RFC 9562): the first 48 bits are the start time in milliseconds. */
public final class ActivityIds {

    private static final SecureRandom RANDOM = new SecureRandom();

    private ActivityIds() {
    }

    public static UUID at(Instant start) {
        long high = (start.toEpochMilli() << 16) | 0x7000 | RANDOM.nextInt(1 << 12);
        long low = (RANDOM.nextLong() & 0x3FFF_FFFF_FFFF_FFFFL) | 0x8000_0000_0000_0000L;
        return new UUID(high, low);
    }

    public static Instant startOf(UUID id) {
        if (id.version() != 7) {
            throw new IllegalArgumentException("an activity id must be a UUIDv7");
        }
        return Instant.ofEpochMilli(id.getMostSignificantBits() >>> 16);
    }
}
