package com.engineeringwithspringboot.showcase.paymentsystem.webhooks.deliveries;

import static java.nio.charset.StandardCharsets.UTF_8;

import java.security.GeneralSecurityException;
import java.time.Instant;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * {@code Copperbell-Signature} (contracts/events.md): the time is signed with the body, so a captured webhook can't be
 * sent again later as a fresh one.
 */
final class Signature {

    private Signature() {
    }

    static String header(String secret, Instant at, byte[] body) {
        var seconds = at.getEpochSecond();
        try {
            var mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(UTF_8), "HmacSHA256"));
            mac.update((seconds + ".").getBytes(UTF_8));
            return "t=" + seconds + ",v1=" + HexFormat.of().formatHex(mac.doFinal(body));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
