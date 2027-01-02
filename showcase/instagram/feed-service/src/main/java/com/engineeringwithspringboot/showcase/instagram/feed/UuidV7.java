package com.engineeringwithspringboot.showcase.instagram.feed;

import java.time.Instant;
import java.util.UUID;

/** Post ids are UUIDv7 (RFC 9562): 48 bits of Unix time in milliseconds, then random bits. As text they sort by time. */
public final class UuidV7 {

    private UuidV7() {
    }

    /** Not larger than any id made at {@code at} or later, and larger than every id made before. */
    public static String firstAt(Instant at) {
        return new UUID(at.toEpochMilli() << 16 | 0x7000L, 0x8000_0000_0000_0000L).toString();
    }

    public static Instant timeOf(String id) {
        return Instant.ofEpochMilli(UUID.fromString(id).getMostSignificantBits() >>> 16);
    }
}
