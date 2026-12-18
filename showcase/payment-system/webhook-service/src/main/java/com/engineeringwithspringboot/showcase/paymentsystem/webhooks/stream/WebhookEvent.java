package com.engineeringwithspringboot.showcase.paymentsystem.webhooks.stream;

import static java.nio.charset.StandardCharsets.UTF_8;

import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/** The body merchants receive (contracts/events/webhook-event.schema.json), in the order it is written. */
@JsonPropertyOrder({"id", "type", "created", "data"})
record WebhookEvent(String id, String type, long created, Data data) {

    record Data(PaymentIntent object) {
    }

    @JsonPropertyOrder({"id", "object", "amount", "currency", "status", "lastError"})
    record PaymentIntent(String id, String object, long amount, String currency, String status, String lastError) {
    }

    static WebhookEvent of(IntentChange change, String type) {
        var intent = change.after();
        var lastError = type.equals("payment_intent.payment_failed") ? intent.lastError() : null;
        return new WebhookEvent(id(intent.id(), change.source().lsn()), type,
                Math.floorDiv(change.source().committedMs(), 1000L),
                new Data(new PaymentIntent(intent.id(), "payment_intent", intent.amount(), intent.currency(),
                        intent.status(), lastError)));
    }

    /** Computed from the change, not random: the same change read again makes the same event. */
    static String id(String paymentIntent, long lsn) {
        try {
            var digest = MessageDigest.getInstance("SHA-256").digest((paymentIntent + "|" + lsn).getBytes(UTF_8));
            return "evt_" + HexFormat.of().formatHex(digest, 0, 12);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
