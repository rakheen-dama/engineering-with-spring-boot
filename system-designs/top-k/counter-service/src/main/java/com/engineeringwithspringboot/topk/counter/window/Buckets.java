package com.engineeringwithspringboot.topk.counter.window;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;

/** The UTC bucket an instant falls in, at each grain the counts are kept. */
public final class Buckets {

    private Buckets() {
    }

    public static Instant minute(Instant t) {
        return t.truncatedTo(ChronoUnit.MINUTES);
    }

    public static Instant hour(Instant t) {
        return t.truncatedTo(ChronoUnit.HOURS);
    }

    public static Instant day(Instant t) {
        return t.truncatedTo(ChronoUnit.DAYS);
    }

    public static Instant month(Instant t) {
        return t.atZone(ZoneOffset.UTC).truncatedTo(ChronoUnit.DAYS)
                .with(TemporalAdjusters.firstDayOfMonth()).toInstant();
    }
}
