package com.engineeringwithspringboot.showcase.topk.loaningest.support;

import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;

/** Times as the contracts write them: UTC, always three digits of milliseconds, cut and never rounded. */
public final class Times {

    private static final DateTimeFormatter MILLIS = new DateTimeFormatterBuilder().appendInstant(3).toFormatter();

    private Times() {
    }

    public static String text(Instant time) {
        return MILLIS.format(time);
    }
}
