package com.engineeringwithspringboot.showcase.paymentsystem.gateway;

import static java.nio.charset.StandardCharsets.UTF_8;

import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * A merchant's server, signing as contracts/signing.md says; written apart from the gateway's code. The fields can be
 * changed after signing, as someone in the middle would.
 */
record Signed(String method, String target, String publishableKey, String timestamp, String nonce,
              String idempotencyKey, String body, String signature) {

    static Signed request(Services.Merchant merchant, String method, String target, String idempotencyKey, String body) {
        return at(Instant.now().getEpochSecond(), merchant, method, target, idempotencyKey, body);
    }

    static Signed at(long epochSecond, Services.Merchant merchant, String method, String target, String idempotencyKey,
                     String body) {
        var timestamp = String.valueOf(epochSecond);
        var nonce = UUID.randomUUID().toString();
        return new Signed(method, target, merchant.publishableKey(), timestamp, nonce, idempotencyKey, body,
                sign(merchant.secretKey(), timestamp, nonce, method, target, idempotencyKey, body));
    }

    static Signed get(String target) {
        return request(Services.DEMO, "GET", target, null, "");
    }

    static Signed charge(String idempotencyKey) {
        return request(Services.DEMO, "POST", "/v1/payment-intents/pi_0123456789abcdefABCDEFgh/transactions",
                idempotencyKey, "{\"paymentMethod\":\"tok_0123456789abcdefABCDEFgh\"}");
    }

    HttpRequest.Builder to(int port) {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + target))
                .method(method, body.isEmpty() ? BodyPublishers.noBody() : BodyPublishers.ofString(body))
                .header("X-Api-Key", publishableKey).header("X-Timestamp", timestamp).header("X-Nonce", nonce)
                .header("X-Signature", signature);
        if (!body.isEmpty()) {
            request.header("Content-Type", "application/json");
        }
        return idempotencyKey == null ? request : request.header("Idempotency-Key", idempotencyKey);
    }

    Signed withTarget(String other) {
        return new Signed(method, other, publishableKey, timestamp, nonce, idempotencyKey, body, signature);
    }

    Signed withBody(String other) {
        return new Signed(method, target, publishableKey, timestamp, nonce, idempotencyKey, other, signature);
    }

    Signed withTimestamp(String other) {
        return new Signed(method, target, publishableKey, other, nonce, idempotencyKey, body, signature);
    }

    Signed withIdempotencyKey(String other) {
        return new Signed(method, target, publishableKey, timestamp, nonce, other, body, signature);
    }

    Signed withNonce(String other) {
        return new Signed(method, target, publishableKey, timestamp, other, idempotencyKey, body, signature);
    }

    Signed withMethod(String other) {
        return new Signed(other, target, publishableKey, timestamp, nonce, idempotencyKey, body, signature);
    }

    static String sign(String secretKey, String timestamp, String nonce, String method, String target,
                       String idempotencyKey, String body) {
        try {
            var bodyHash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(body.getBytes(UTF_8)));
            var canonical = timestamp + "\n" + nonce + "\n" + method + "\n" + target + "\n"
                    + (idempotencyKey == null ? "" : idempotencyKey) + "\n" + bodyHash;
            var mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secretKey.getBytes(UTF_8), "HmacSHA256"));
            return "v1=" + HexFormat.of().formatHex(mac.doFinal(canonical.getBytes(UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
