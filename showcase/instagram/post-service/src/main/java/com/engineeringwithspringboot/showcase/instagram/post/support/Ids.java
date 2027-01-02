package com.engineeringwithspringboot.showcase.instagram.post.support;

import java.security.SecureRandom;
import java.time.Instant;
import java.util.UUID;
import java.util.regex.Pattern;

/** Ids of drafts and posts: UUIDs in lower case, which is how the tables have them. */
public final class Ids {

    private static final Pattern FORM = Pattern.compile("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");
    private static final SecureRandom RANDOM = new SecureRandom();

    private Ids() {
    }

    public static boolean isOne(String text) {
        return FORM.matcher(text).matches();
    }

    /** From a path: nothing can be at an address that isn't an id. */
    public static String there(String text) {
        if (!isOne(text)) {
            throw new Refused(Refused.Code.NOT_FOUND);
        }
        return text;
    }

    /** From a parameter or a body; null stays null. */
    public static String valid(String field, String text) {
        if (text != null && !isOne(text)) {
            throw new InvalidInput(field, "must be an id");
        }
        return text;
    }

    /** A UUIDv7 (RFC 9562): 48 bits of time in milliseconds, then chance. As text they sort by time, so a post's id is a sort key and a cursor. */
    public static String timed(Instant at) {
        return new UUID((at.toEpochMilli() << 16) | 0x7000L | (RANDOM.nextLong() & 0x0FFFL),
                (RANDOM.nextLong() & 0x3FFF_FFFF_FFFF_FFFFL) | 0x8000_0000_0000_0000L).toString();
    }

    /** The time in an id made by {@link #timed}. */
    public static Instant timeOf(String id) {
        return Instant.ofEpochMilli(UUID.fromString(id).getMostSignificantBits() >>> 16);
    }
}
