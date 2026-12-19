package com.engineeringwithspringboot.newsfeed.posts;

import java.security.SecureRandom;
import java.time.Instant;
import java.util.UUID;

/**
 * Post ids are UUIDv7 (RFC 9562): 48 bits of Unix time in milliseconds, then random bits. As strings they sort by time,
 * and two posts of one millisecond still have different ids, so an id is a sort key and a cursor at once (episode 2).
 */
public final class UuidV7 {

    private static final SecureRandom RANDOM = new SecureRandom();

    private UuidV7() {
    }

    static String next(Instant at) {
        return of(at.toEpochMilli(), RANDOM.nextLong(), RANDOM.nextLong());
    }

    public static Instant timeOf(String id) {
        return Instant.ofEpochMilli(UUID.fromString(id).getMostSignificantBits() >>> 16);
    }

    private static String of(long millis, long randomA, long randomB) {
        return new UUID((millis << 16) | 0x7000L | (randomA & 0x0FFFL),
                (randomB & 0x3FFF_FFFF_FFFF_FFFFL) | 0x8000_0000_0000_0000L).toString();
    }
}
