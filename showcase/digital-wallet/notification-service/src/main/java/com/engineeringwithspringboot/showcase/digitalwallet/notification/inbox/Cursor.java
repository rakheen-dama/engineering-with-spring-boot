package com.engineeringwithspringboot.showcase.digitalwallet.notification.inbox;

import com.engineeringwithspringboot.showcase.digitalwallet.notification.support.InvalidInput;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.regex.Pattern;

/** Where a page ended: when its last one happened (microseconds, as Postgres keeps it) and its place among equals. */
record Cursor(long occurredAtMicros, long seq) {

    private static final Pattern SHAPE = Pattern.compile("([0-9]{1,16})\\.([0-9]{1,18})");

    static Cursor after(Instant occurredAt, long seq) {
        return new Cursor(ChronoUnit.MICROS.between(Instant.EPOCH, occurredAt), seq);
    }

    static Cursor parse(String text) {
        try {
            var match = SHAPE.matcher(new String(Base64.getUrlDecoder().decode(text), StandardCharsets.US_ASCII));
            if (match.matches()) {
                return new Cursor(Long.parseLong(match.group(1)), Long.parseLong(match.group(2)));
            }
        } catch (IllegalArgumentException notBase64) {
            // refused below
        }
        throw new InvalidInput("cursor", "is not one this API gave out");
    }

    String text() {
        return Base64.getUrlEncoder().withoutPadding()
                .encodeToString((occurredAtMicros + "." + seq).getBytes(StandardCharsets.US_ASCII));
    }

    OffsetDateTime occurredAt() {
        return Instant.EPOCH.plus(occurredAtMicros, ChronoUnit.MICROS).atOffset(ZoneOffset.UTC);
    }
}
