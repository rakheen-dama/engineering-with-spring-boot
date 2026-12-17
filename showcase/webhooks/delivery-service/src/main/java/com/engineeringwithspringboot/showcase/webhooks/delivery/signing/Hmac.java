package com.engineeringwithspringboot.showcase.webhooks.delivery.signing;

import java.security.GeneralSecurityException;
import java.util.Base64;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/** HMAC-SHA256 with a Standard Webhooks secret: the key is the base64-decoded part after {@code whsec_}. */
final class Hmac {

    private Hmac() {
    }

    static byte[] sha256(String secret, byte[] message) {
        var key = Base64.getDecoder().decode(secret.startsWith("whsec_") ? secret.substring(6) : secret);
        try {
            var mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return mac.doFinal(message);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
