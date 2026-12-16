package com.engineeringwithspringboot.digitalwallet.funding.webhook;

import com.engineeringwithspringboot.digitalwallet.funding.FundingProperties;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.stereotype.Component;

/**
 * Checks {@code Network-Signature: t=<unix seconds>,v1=<hex HMAC-SHA256 of "t.body">} with the shared secret, the way
 * Stripe's {@code Stripe-Signature} is checked: anyone can POST to a public webhook URL, and a forged
 * {@code charge.succeeded} would create money. A timestamp older than the tolerance is refused (a replayed request).
 */
@Component
class Signature {

    private final FundingProperties properties;

    Signature(FundingProperties properties) {
        this.properties = properties;
    }

    boolean valid(String header, String body) {
        if (header == null) {
            return false;
        }
        String timestamp = null, signature = null;
        for (var part : header.split(",")) {
            var kv = part.trim().split("=", 2);
            if (kv.length == 2 && kv[0].equals("t")) {
                timestamp = kv[1];
            } else if (kv.length == 2 && kv[0].equals("v1")) {
                signature = kv[1];
            }
        }
        if (timestamp == null || signature == null) {
            return false;
        }
        long age;
        try {
            age = Math.abs(Instant.now().getEpochSecond() - Long.parseLong(timestamp));
        } catch (NumberFormatException e) {
            return false;
        }
        if (age > properties.signatureTolerance().toSeconds()) {
            return false;
        }
        try {
            var mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(properties.webhookSecret().getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            var expected = mac.doFinal((timestamp + "." + body).getBytes(StandardCharsets.UTF_8));
            return MessageDigest.isEqual(expected, HexFormat.of().parseHex(signature));
        } catch (IllegalArgumentException e) {
            return false;
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
