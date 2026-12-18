package com.engineeringwithspringboot.showcase.paymentsystem.gateway.auth;

import static java.nio.charset.StandardCharsets.UTF_8;

import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/** What a merchant signs (contracts/signing.md). {@code target} is the path and query as sent on the wire. */
record RequestSignature(String timestamp, String nonce, String method, String target, String idempotencyKey,
                        byte[] body) {

    String canonical() {
        return String.join("\n", timestamp, nonce, method, target, idempotencyKey, sha256(body));
    }

    String sign(String secretKey) {
        try {
            var mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secretKey.getBytes(UTF_8), "HmacSHA256"));
            return "v1=" + HexFormat.of().formatHex(mac.doFinal(canonical().getBytes(UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    boolean matches(String signature, String secretKey) {
        return MessageDigest.isEqual(sign(secretKey).getBytes(UTF_8), signature.getBytes(UTF_8));
    }

    private static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
