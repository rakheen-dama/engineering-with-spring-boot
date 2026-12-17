package com.engineeringwithspringboot.topk.systemtests.support;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;

/** The windows as the API contract defines them, computed by the test on its own: [start, end) at a moment. */
public final class Windows {

    public record Bounds(Instant start, Instant end) {
        boolean contains(Instant t) {
            return !t.isBefore(start) && t.isBefore(end);
        }
    }

    private Windows() {
    }

    public static Bounds of(String window, Instant now) {
        return switch (window) {
            case "hour" -> {
                var end = now.truncatedTo(ChronoUnit.HOURS);
                yield new Bounds(end.minus(Duration.ofHours(1)), end);
            }
            case "day" -> {
                var end = now.truncatedTo(ChronoUnit.DAYS);
                yield new Bounds(end.minus(Duration.ofDays(1)), end);
            }
            case "month" -> {
                var end = now.atZone(ZoneOffset.UTC).truncatedTo(ChronoUnit.DAYS)
                        .with(TemporalAdjusters.firstDayOfMonth());
                yield new Bounds(end.minusMonths(1).toInstant(), end.toInstant());
            }
            case "all-time" -> new Bounds(Instant.EPOCH, Instant.MAX);
            case "rolling-hour" -> {
                var end = now.truncatedTo(ChronoUnit.MINUTES);
                yield new Bounds(end.minus(Duration.ofHours(1)), end);
            }
            default -> throw new IllegalArgumentException(window);
        };
    }
}
