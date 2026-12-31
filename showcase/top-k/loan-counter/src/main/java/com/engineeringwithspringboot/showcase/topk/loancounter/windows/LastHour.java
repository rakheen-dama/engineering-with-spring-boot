package com.engineeringwithspringboot.showcase.topk.loancounter.windows;

import java.time.Duration;
import java.time.Instant;

/** The last 60 minutes, as 60 whole minutes: {@code minute} is the last of them, the one under way (contracts/windows.md). */
public record LastHour(Instant minute) {

    private static final Duration A_MINUTE = Duration.ofMinutes(1);

    /** The first minute that is in it. */
    public Instant start() {
        return minute.minus(Duration.ofMinutes(59));
    }

    /** The first one after it. */
    public Instant end() {
        return minute.plus(A_MINUTE);
    }

    public boolean holds(Instant aMinute) {
        return !aMinute.isBefore(start()) && aMinute.isBefore(end());
    }
}
