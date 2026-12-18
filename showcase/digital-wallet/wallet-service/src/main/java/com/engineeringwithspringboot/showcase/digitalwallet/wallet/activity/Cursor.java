package com.engineeringwithspringboot.showcase.digitalwallet.wallet.activity;

import com.engineeringwithspringboot.showcase.digitalwallet.wallet.support.InvalidInput;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.regex.Pattern;

/** Where a page of movements ended: the last one's time (microseconds, as Postgres keeps it) and id. Opaque to clients. */
record Cursor(long micros, String id) {

    /** Before the newest. */
    static final Cursor START = new Cursor(9_999_999_999_999_999L, "");

    private static final Pattern SHAPE = Pattern.compile("([0-9]{1,16})\\.(mv_[0-9A-Za-z]{24})");

    static Cursor after(Instant occurredAt, String id) {
        return new Cursor(ChronoUnit.MICROS.between(Instant.EPOCH, occurredAt), id);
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
        throw new InvalidInput("cursor", "is not one this list gave out");
    }

    String text() {
        return Base64.getUrlEncoder().withoutPadding()
                .encodeToString((micros + "." + id).getBytes(StandardCharsets.US_ASCII));
    }

    OffsetDateTime occurredAt() {
        return Instant.EPOCH.plus(micros, ChronoUnit.MICROS).atOffset(ZoneOffset.UTC);
    }
}
