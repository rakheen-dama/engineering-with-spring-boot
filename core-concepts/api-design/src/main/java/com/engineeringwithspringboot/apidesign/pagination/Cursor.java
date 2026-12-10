package com.engineeringwithspringboot.apidesign.pagination;

import com.engineeringwithspringboot.apidesign.errors.ApiException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Base64;

/**
 * A bookmark: the sort key of the last row the client saw, {@code (created_at, id)}. Opaque to clients (base64url),
 * so its format can change without breaking them. {@code id} breaks ties between rows created in the same
 * microsecond.
 */
public record Cursor(OffsetDateTime createdAt, long id) {

    public static Cursor after(EventSummary row) {
        return new Cursor(row.createdAt(), row.id());
    }

    public String encode() {
        long micros = ChronoUnit.MICROS.between(Instant.EPOCH, createdAt.toInstant());
        return Base64.getUrlEncoder().withoutPadding()
                .encodeToString((micros + ":" + id).getBytes(StandardCharsets.US_ASCII));
    }

    public static Cursor decode(String encoded) {
        try {
            var parts = new String(Base64.getUrlDecoder().decode(encoded), StandardCharsets.US_ASCII).split(":");
            var at = Instant.EPOCH.plus(Long.parseLong(parts[0]), ChronoUnit.MICROS);
            return new Cursor(OffsetDateTime.ofInstant(at, ZoneOffset.UTC), Long.parseLong(parts[1]));
        } catch (RuntimeException e) {
            throw ApiException.badRequest("INVALID_CURSOR", "Not a cursor this API issued");
        }
    }
}
