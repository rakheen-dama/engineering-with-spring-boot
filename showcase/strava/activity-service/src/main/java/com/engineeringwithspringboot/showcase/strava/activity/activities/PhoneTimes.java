package com.engineeringwithspringboot.showcase.strava.activity.activities;

import com.engineeringwithspringboot.showcase.strava.activity.support.InvalidInput;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/**
 * Which times from a phone are believed: at most 10 minutes ahead of ours, for a clock that is off, and 365 days old. Else one
 * wrong clock would put a run on top of every friend's feed for years.
 */
@Component
class PhoneTimes {

    private static final long AHEAD = Duration.ofMinutes(10).toMillis();
    private static final long BACK = Duration.ofDays(365).toMillis();
    private static final Pattern UUID_V7 = Pattern.compile("[0-9a-f]{8}-[0-9a-f]{4}-7[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}");

    private final InstantSource clock;

    PhoneTimes(InstantSource clock) {
        this.clock = clock;
    }

    void check(String field, Instant at) {
        var now = Instant.ofEpochMilli(clock.millis());
        if (at.isAfter(now.plusMillis(AHEAD))) {
            throw new InvalidInput(field, "is more than 10 minutes ahead");
        }
        if (at.isBefore(now.minusMillis(BACK))) {
            throw new InvalidInput(field, "is more than 365 days ago");
        }
    }

    /** An activity's id, whose first 48 bits are the start. */
    UUID checkId(String text) {
        var id = readId(text);
        if (id == null) {
            throw new InvalidInput("activityId", "must be a UUIDv7 in small letters");
        }
        check("activityId", Instant.ofEpochMilli(id.getMostSignificantBits() >>> 16));
        return id;
    }

    /** Null if it can't be one: then nobody has saved anything under it. */
    static UUID readId(String text) {
        return UUID_V7.matcher(text).matches() ? UUID.fromString(text) : null;
    }
}
