package com.engineeringwithspringboot.topk.counter.window;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;
import java.util.Arrays;

/**
 * The windows a reader can ask for. Tumbling and aligned to UTC calendar boundaries, as the requirements say: at
 * 10:06 "the last hour" is 09:00-10:00. The rolling hour (episode 9) slides by the minute: at 10:06 it is 09:06-10:06.
 */
public enum Window {

    HOUR("hour"),
    DAY("day"),
    MONTH("month"),
    ALL_TIME("all-time"),
    ROLLING_HOUR("rolling-hour");

    private final String key;

    Window(String key) {
        this.key = key;
    }

    public String key() {
        return key;
    }

    public static Window of(String key) {
        return Arrays.stream(values()).filter(w -> w.key.equals(key)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("unknown window " + key));
    }

    /** The window as it is at {@code now}: [start, end). */
    public Bounds bounds(Instant now) {
        var utc = now.atZone(ZoneOffset.UTC);
        return switch (this) {
            case HOUR -> {
                var end = now.truncatedTo(ChronoUnit.HOURS);
                yield new Bounds(end.minus(Duration.ofHours(1)), end);
            }
            case DAY -> {
                var end = now.truncatedTo(ChronoUnit.DAYS);
                yield new Bounds(end.minus(Duration.ofDays(1)), end);
            }
            case MONTH -> {
                var end = utc.truncatedTo(ChronoUnit.DAYS).with(TemporalAdjusters.firstDayOfMonth());
                yield new Bounds(end.minusMonths(1).toInstant(), end.toInstant());
            }
            case ALL_TIME -> new Bounds(Instant.EPOCH, now);
            case ROLLING_HOUR -> {
                var end = now.truncatedTo(ChronoUnit.MINUTES);
                yield new Bounds(end.minus(Duration.ofHours(1)), end);
            }
        };
    }
}
