package com.engineeringwithspringboot.topk.reads;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;
import java.util.Arrays;
import java.util.Optional;

/** The windows a reader can ask for (this service's own copy of the definitions in the API contract). */
enum Window {

    HOUR("hour"),
    DAY("day"),
    MONTH("month"),
    ALL_TIME("all-time"),
    ROLLING_HOUR("rolling-hour");

    final String key;

    Window(String key) {
        this.key = key;
    }

    static Optional<Window> of(String key) {
        return Arrays.stream(values()).filter(w -> w.key.equals(key)).findFirst();
    }

    /** Where the window starts at {@code now}: what a cached answer is keyed by (all time: the epoch). */
    Instant start(Instant now) {
        return switch (this) {
            case HOUR -> now.truncatedTo(ChronoUnit.HOURS).minus(Duration.ofHours(1));
            case DAY -> now.truncatedTo(ChronoUnit.DAYS).minus(Duration.ofDays(1));
            case MONTH -> now.atZone(ZoneOffset.UTC).truncatedTo(ChronoUnit.DAYS)
                    .with(TemporalAdjusters.firstDayOfMonth()).minusMonths(1).toInstant();
            case ALL_TIME -> Instant.EPOCH;
            case ROLLING_HOUR -> now.truncatedTo(ChronoUnit.MINUTES).minus(Duration.ofHours(1));
        };
    }
}
