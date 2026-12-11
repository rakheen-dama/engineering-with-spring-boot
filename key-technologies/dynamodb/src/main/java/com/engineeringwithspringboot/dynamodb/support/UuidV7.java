package com.engineeringwithspringboot.dynamodb.support;

import java.security.SecureRandom;
import java.time.InstantSource;
import java.util.UUID;

/**
 * A UUIDv7 (RFC 9562): the first 48 bits are the Unix time in milliseconds, so the string sorts by time; the
 * remaining 74 bits are random, so two ids from the same millisecond differ. Order inside one millisecond is
 * arbitrary.
 */
public final class UuidV7 {

    private static final SecureRandom RANDOM = new SecureRandom();

    public static String next(InstantSource clock) {
        long millis = clock.millis();
        long high = (millis << 16) | 0x7000L | (RANDOM.nextLong() & 0x0FFFL);           // time, version 7, rand_a
        long low = (RANDOM.nextLong() & 0x3FFF_FFFF_FFFF_FFFFL) | 0x8000_0000_0000_0000L; // variant 10, rand_b
        return new UUID(high, low).toString();
    }

    private UuidV7() {
    }
}
