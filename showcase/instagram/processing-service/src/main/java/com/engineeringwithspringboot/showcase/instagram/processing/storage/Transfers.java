package com.engineeringwithspringboot.showcase.instagram.processing.storage;

import java.time.Duration;

/** How long one file may be on its way between storage and here. */
public final class Transfers {

    private static final Duration LEAST = Duration.ofMinutes(2);
    private static final long BYTES_A_SECOND = 5_000_000;

    private Transfers() {
    }

    /** Two minutes, or what it takes at 5 MB/s. */
    public static Duration time(long bytes) {
        var slow = Duration.ofSeconds(Math.ceilDiv(Math.max(0, bytes), BYTES_A_SECOND));
        return slow.compareTo(LEAST) > 0 ? slow : LEAST;
    }
}
