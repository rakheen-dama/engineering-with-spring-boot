package com.engineeringwithspringboot.showcase.strava.leaderboard.boards;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;

/** One board in Redis: a type, a region ({@link #WORLD} or a country), and a UTC day or, without one, all time. */
public record Board(String type, String region, LocalDate day) {

    public static final String WORLD = "world";
    /** A month's 30 days, and one to spare. */
    static final int DAYS_KEPT = 31;

    String key() {
        return day == null ? "board:total:" + type + ":" + region : "board:day:" + type + ":" + region + ":" + day;
    }

    /** When no window reaches back to it any more; null: never. */
    Instant expires() {
        return day == null ? null : day.plusDays(DAYS_KEPT + 1).atStartOfDay(ZoneOffset.UTC).toInstant();
    }

    static LocalDate today() {
        return LocalDate.now(ZoneOffset.UTC);
    }

    /** Whether a window, today's or a later one, can still reach that day. */
    public boolean isKept() {
        return day == null || day.isAfter(today().minusDays(DAYS_KEPT));
    }
}
