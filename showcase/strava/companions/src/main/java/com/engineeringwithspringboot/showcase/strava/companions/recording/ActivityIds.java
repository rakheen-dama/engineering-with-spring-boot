package com.engineeringwithspringboot.showcase.strava.companions.recording;

import java.security.SecureRandom;
import java.util.UUID;

/** Activity ids are UUIDv7, made on the phone: the first 48 bits are the start in milliseconds, the rest is random. */
public final class ActivityIds {

    private static final SecureRandom RANDOM = new SecureRandom();

    private ActivityIds() {
    }

    public static UUID newAt(long startMillis) {
        return at(startMillis, RANDOM.nextLong());
    }

    /** The same start and the same random bits give the same id. */
    public static UUID at(long startMillis, long random) {
        return new UUID(startMillis << 16 | 0x7000 | random >>> 52, random & 0x3FFF_FFFF_FFFF_FFFFL | 0x8000_0000_0000_0000L);
    }
}
