package com.engineeringwithspringboot.showcase.paymentsystem.shop.copperbell;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/** The two signatures a merchant needs: its own on requests (contracts/signing.md), Copperbell's on webhooks (events.md). */
public final class Signing {

    private Signing() {
    }

    /** @param target the path as sent, with its query; @param idempotencyKey or null */
    public static String request(String secretKey, String timestamp, String nonce, String method, String target,
                                 String idempotencyKey, byte[] body) {
        var canonical = String.join("\n", timestamp, nonce, method, target,
                idempotencyKey == null ? "" : idempotencyKey, HexFormat.of().formatHex(sha256(body)));
        return "v1=" + hmac(secretKey, canonical.getBytes(StandardCharsets.UTF_8));
    }

    /** The {@code v1} of a webhook sent at {@code timestamp}, over the body's bytes as they came. */
    public static String webhook(String secret, String timestamp, byte[] body) {
        var prefix = (timestamp + ".").getBytes(StandardCharsets.UTF_8);
        var signed = new byte[prefix.length + body.length];
        System.arraycopy(prefix, 0, signed, 0, prefix.length);
        System.arraycopy(body, 0, signed, prefix.length, body.length);
        return hmac(secret, signed);
    }

    private static String hmac(String key, byte[] message) {
        try {
            var mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(message));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private static byte[] sha256(byte[] bytes) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(bytes);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
