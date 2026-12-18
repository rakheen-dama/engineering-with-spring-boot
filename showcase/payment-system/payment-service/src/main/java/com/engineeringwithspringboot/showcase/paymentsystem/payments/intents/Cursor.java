package com.engineeringwithspringboot.showcase.paymentsystem.payments.intents;

import com.engineeringwithspringboot.showcase.paymentsystem.payments.support.InvalidInput;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.regex.Pattern;

/** Where a page of payments ended: the last one's creation time (microseconds, as Postgres keeps it) and id. */
record Cursor(long createdAtMicros, String id) {

    private static final Pattern SHAPE = Pattern.compile("([0-9]{1,16})\\.(pi_[0-9A-Za-z]{24})");

    static Cursor after(Instant createdAt, String id) {
        return new Cursor(ChronoUnit.MICROS.between(Instant.EPOCH, createdAt), id);
    }

    static Cursor parse(String text) {
        try {
            var plain = new String(Base64.getUrlDecoder().decode(text), StandardCharsets.US_ASCII);
            var match = SHAPE.matcher(plain);
            if (match.matches()) {
                return new Cursor(Long.parseLong(match.group(1)), match.group(2));
            }
        } catch (IllegalArgumentException notBase64) {
            // refused below
        }
        throw new InvalidInput("cursor", "is not one this API gave out");
    }

    String text() {
        return Base64.getUrlEncoder().withoutPadding()
                .encodeToString((createdAtMicros + "." + id).getBytes(StandardCharsets.US_ASCII));
    }

    OffsetDateTime createdAt() {
        return Instant.EPOCH.plus(createdAtMicros, ChronoUnit.MICROS).atOffset(ZoneOffset.UTC);
    }
}
