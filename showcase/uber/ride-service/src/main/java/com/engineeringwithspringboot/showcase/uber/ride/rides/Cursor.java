package com.engineeringwithspringboot.showcase.uber.ride.rides;

import static java.nio.charset.StandardCharsets.UTF_8;

import com.engineeringwithspringboot.showcase.uber.ride.support.InvalidInput;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;
import java.util.regex.Pattern;

/** The last ride of a page, and so where the next one begins, whatever has been requested meanwhile. */
record Cursor(Instant requestedAt, UUID rideId) {

    private static final Cursor START = new Cursor(Instant.parse("9999-01-01T00:00:00Z"), new UUID(-1, -1));
    private static final Pattern POSITION = Pattern.compile("([0-9]{1,14})\\|([0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12})");

    static String after(Ride last) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString((last.requestedAt().toEpochMilli() + "|" + last.rideId()).getBytes(UTF_8));
    }

    static Cursor read(String cursor) {
        if (cursor == null || cursor.isEmpty()) {
            return START;
        }
        try {
            var position = POSITION.matcher(new String(Base64.getUrlDecoder().decode(cursor), UTF_8));
            if (position.matches()) {
                return new Cursor(Instant.ofEpochMilli(Long.parseLong(position.group(1))), UUID.fromString(position.group(2)));
            }
        } catch (IllegalArgumentException e) {
            // not even base64
        }
        throw new InvalidInput("cursor", "must be the nextCursor of the page before");
    }
}
