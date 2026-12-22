package com.engineeringwithspringboot.showcase.strava.activity.activities;

import static java.nio.charset.StandardCharsets.UTF_8;

import com.engineeringwithspringboot.showcase.strava.activity.support.InvalidInput;
import java.time.Instant;
import java.util.Base64;
import java.util.Comparator;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * The last activity of a page, and so where the next one begins, whatever was saved meanwhile. With the athlete: two of them may
 * have an activity with the same id and the same end.
 */
record Cursor(Instant endedAt, UUID id, String athleteId) {

    /** As Postgres orders them: ids byte by byte. */
    static final Comparator<ActivityCard> NEWEST_FIRST = Comparator.comparing(ActivityCard::endedAt)
            .thenComparing(card -> card.activityId().toString()).thenComparing(card -> card.athlete().athleteId()).reversed();

    /** Before every activity; "~" sorts after every id. */
    private static final Cursor START = new Cursor(Instant.parse("9999-01-01T00:00:00Z"), new UUID(-1, -1), "~");
    private static final Pattern POSITION =
            Pattern.compile("([0-9]{1,14})\\|([0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12})\\|([a-z][a-z0-9-]{1,31})");

    static String after(ActivityCard last) {
        var position = last.endedAt().toEpochMilli() + "|" + last.activityId() + "|" + last.athlete().athleteId();
        return Base64.getUrlEncoder().withoutPadding().encodeToString(position.getBytes(UTF_8));
    }

    static Cursor read(String cursor) {
        if (cursor == null || cursor.isEmpty()) {
            return START;
        }
        try {
            var position = POSITION.matcher(new String(Base64.getUrlDecoder().decode(cursor), UTF_8));
            if (position.matches()) {
                return new Cursor(Instant.ofEpochMilli(Long.parseLong(position.group(1))), UUID.fromString(position.group(2)),
                        position.group(3));
            }
        } catch (IllegalArgumentException e) {
            // not even base64
        }
        throw new InvalidInput("cursor", "must be the nextCursor of the page before");
    }
}
