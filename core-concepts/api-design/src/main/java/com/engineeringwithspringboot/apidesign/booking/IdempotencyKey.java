package com.engineeringwithspringboot.apidesign.booking;

import com.engineeringwithspringboot.apidesign.errors.ApiException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * The client names each logical operation with an {@code Idempotency-Key}. In one transaction: claim the key
 * (the primary key makes a concurrent copy wait for us, then see our row), book, store the reply. A retry with
 * the same key gets the stored reply back, byte for byte, and books nothing; the same key with a different body
 * is a client bug, refused with 422 (draft-ietf-httpapi-idempotency-key-header). A booking that fails rolls the
 * key back too, so the client may retry it.
 */
@Component("idempotency-key")
class IdempotencyKey implements BookingIntake {

    private final Bookings bookings;
    private final BookingObserver observer;
    private final JdbcClient jdbc;
    private final TransactionTemplate tx;
    private final JsonMapper json;

    IdempotencyKey(Bookings bookings, BookingObserver observer, JdbcClient jdbc, TransactionTemplate tx,
                   JsonMapper json) {
        this.bookings = bookings;
        this.observer = observer;
        this.jdbc = jdbc;
        this.tx = tx;
        this.json = json;
    }

    record Stored(String requestHash, int status, String body) {
    }

    @Override
    public ResponseEntity<Booking> book(String user, long eventId, BookingRequest request, String key) {
        if (key == null || key.isBlank()) {
            throw ApiException.badRequest("IDEMPOTENCY_KEY_REQUIRED", "Send an Idempotency-Key header with each booking");
        }
        var hash = sha256(eventId + ":" + json.writeValueAsString(request));
        var reply = tx.execute(status -> {
            int claimed = jdbc.sql("""
                    INSERT INTO idempotency_keys (user_name, key, request_hash, status, body) VALUES (?, ?, ?, 0, '')
                    ON CONFLICT DO NOTHING
                    """).params(user, key, hash).update();
            if (claimed == 0) {
                var stored = jdbc.sql("SELECT request_hash, status, body FROM idempotency_keys WHERE user_name = ? AND key = ?")
                        .params(user, key).query(Stored.class).single();
                if (!stored.requestHash().equals(hash)) {
                    throw new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "IDEMPOTENCY_KEY_REUSED",
                            "This Idempotency-Key was used for a different request");
                }
                return stored;
            }
            var booking = bookings.book(user, eventId, request);
            var body = json.writeValueAsString(booking);
            jdbc.sql("UPDATE idempotency_keys SET status = 201, body = ? WHERE user_name = ? AND key = ?")
                    .params(body, user, key).update();
            return new Stored(hash, 201, body);
        });
        var booking = json.readValue(reply.body(), Booking.class);
        observer.committed(booking);
        return ResponseEntity.status(reply.status()).location(URI.create("/bookings/" + booking.id())).body(booking);
    }

    static String sha256(String text) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
