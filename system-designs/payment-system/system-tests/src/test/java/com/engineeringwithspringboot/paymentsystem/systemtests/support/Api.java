package com.engineeringwithspringboot.paymentsystem.systemtests.support;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import tools.jackson.databind.JsonNode;

/**
 * A merchant's server calling the payment system's API through the gateway, with its keys: signed requests (the
 * default) or the secret key as a bearer token. {@link #prepare} builds a request without sending it, so a test can
 * play the attacker who captured one.
 */
public final class Api {

    public enum Auth { SIGNED, API_KEY }

    /** A request as it goes over the wire: what an attacker who captured it holds. */
    public record Captured(String method, String path, Map<String, String> headers, String body) {

        public Captured withBody(String other) {
            return new Captured(method, path, headers, other);
        }
    }

    private final URI gateway;
    private final MerchantKeys keys;
    private final Auth auth;

    public Api(URI gateway, MerchantKeys keys, Auth auth) {
        this.gateway = gateway;
        this.keys = keys;
        this.auth = auth;
    }

    public MerchantKeys keys() {
        return keys;
    }

    // ── The API ─────────────────────────────────────────────────────────

    public JsonNode createIntent(long amount) {
        return send(prepare("POST", "/v1/payment-intents", Http.json(Map.of("amount", amount, "currency", "usd",
                "description", "test order")), null)).ok();
    }

    /** Charges an intent with a card, as a merchant server does (no idempotency key). */
    public Http.Response charge(String intentId, String card) {
        return charge(intentId, card, null);
    }

    public Http.Response charge(String intentId, String card, String idempotencyKey) {
        return send(prepare("POST", "/v1/payment-intents/" + intentId + "/transactions", chargeBody(card), idempotencyKey));
    }

    public Http.Response chargeWithToken(String intentId, String token, String idempotencyKey) {
        return send(prepare("POST", "/v1/payment-intents/" + intentId + "/transactions",
                Http.json(Map.of("type", "charge", "paymentMethod", token)), idempotencyKey));
    }

    public JsonNode intent(String intentId) {
        return send(prepare("GET", "/v1/payment-intents/" + intentId, null, null)).ok();
    }

    public Http.Response intentResponse(String intentId) {
        return send(prepare("GET", "/v1/payment-intents/" + intentId, null, null));
    }

    public String status(String intentId) {
        return intent(intentId).path("status").asString();
    }

    public Http.Response history(String intentId) {
        return send(prepare("GET", "/v1/payment-intents/" + intentId + "/history", null, null));
    }

    public JsonNode registerWebhook(URI url) {
        return send(prepare("POST", "/v1/webhook-endpoints", Http.json(Map.of("url", url.toString())), null)).ok();
    }

    /** The merchant's balance in {@code currency}, from the ledger (0 if none yet). */
    public long balance(String currency) {
        for (var b : send(prepare("GET", "/v1/balance", null, null)).ok().path("available")) {
            if (currency.equals(b.path("currency").asString())) {
                return b.path("amount").asLong();
            }
        }
        return 0;
    }

    public JsonNode webhookEndpoints() {
        return send(prepare("GET", "/v1/webhook-endpoints", null, null)).ok();
    }

    public static String chargeBody(String card) {
        var cardFields = new LinkedHashMap<String, Object>();
        cardFields.put("number", card);
        cardFields.put("expMonth", 12);
        cardFields.put("expYear", 2030);
        cardFields.put("cvc", "123");
        return Http.json(Map.of("type", "charge", "card", cardFields));
    }

    // ── Requests ────────────────────────────────────────────────────────

    /** The request, authenticated now (a signed one carries a fresh timestamp and nonce). */
    public Captured prepare(String method, String path, String body, String idempotencyKey) {
        var headers = new LinkedHashMap<String, String>();
        if (idempotencyKey != null) {
            headers.put("Idempotency-Key", idempotencyKey);
        }
        if (auth == Auth.API_KEY) {
            headers.put("Authorization", "Bearer " + keys.secretKey());
        } else {
            var timestamp = String.valueOf(Instant.now().getEpochSecond());
            var nonce = UUID.randomUUID().toString();
            headers.put("X-Api-Key", keys.publishableKey());
            headers.put("X-Timestamp", timestamp);
            headers.put("X-Nonce", nonce);
            headers.put("X-Signature", "v1=" + sign(keys.secretKey(), timestamp, nonce, method, path,
                    body == null ? new byte[0] : body.getBytes(StandardCharsets.UTF_8)));
        }
        return new Captured(method, path, headers, body);
    }

    public Http.Response send(Captured request) {
        return Http.send(request.method(), gateway.resolve(request.path()), request.headers(), request.body(),
                Duration.ofSeconds(30));
    }

    static String sign(String secret, String timestamp, String nonce, String method, String path, byte[] body) {
        try {
            var bodyHash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(body));
            var mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(String.join("\n", timestamp, nonce, method, path, bodyHash)
                    .getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
