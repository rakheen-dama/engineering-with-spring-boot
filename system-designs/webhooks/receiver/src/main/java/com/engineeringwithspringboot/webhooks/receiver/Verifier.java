package com.engineeringwithspringboot.webhooks.receiver;

import static java.nio.charset.StandardCharsets.UTF_8;

import java.io.ByteArrayOutputStream;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Clock;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;

/**
 * Checks that a webhook came from the provider, over the raw body bytes (parsing and re-serialising the JSON first
 * would change them). Standard Webhooks when {@code webhook-signature} is present: any {@code v1} signature over
 * {@code id.timestamp.body} with any of the hook's secrets, and a timestamp within the tolerance. Otherwise the
 * older body-only {@code x-webhook-signature}, the only thing a body-hmac sender gives it to check.
 * Comparisons are constant-time.
 */
@Component
class Verifier {

    private final ReceiverProperties properties;
    private final Clock clock = Clock.systemUTC();

    Verifier(ReceiverProperties properties) {
        this.properties = properties;
    }

    /** "valid", or why not. A malformed signature is a bad signature (401), not an error. */
    String verify(HttpHeaders headers, byte[] body, List<String> secrets) {
        try {
            return check(headers, body, secrets);
        } catch (IllegalArgumentException e) {
            return "bad signature";
        }
    }

    private String check(HttpHeaders headers, byte[] body, List<String> secrets) {
        var standard = headers.getFirst("webhook-signature");
        if (standard != null) {
            var id = headers.getFirst("webhook-id");
            var timestamp = headers.getFirst("webhook-timestamp");
            if (id == null || timestamp == null) {
                return "missing webhook-id or webhook-timestamp";
            }
            long age;
            try {
                age = Math.abs(clock.instant().getEpochSecond() - Long.parseLong(timestamp));
            } catch (NumberFormatException e) {
                return "bad timestamp";
            }
            if (age > properties.tolerance().toSeconds()) {
                return "timestamp outside tolerance";
            }
            var content = new ByteArrayOutputStream();
            content.writeBytes((id + "." + timestamp + ".").getBytes(UTF_8));
            content.writeBytes(body);
            for (var signature : standard.split(" ")) {
                if (!signature.startsWith("v1,")) {
                    continue;
                }
                var given = Base64.getDecoder().decode(signature.substring(3));
                for (var secret : secrets) {
                    if (MessageDigest.isEqual(given, hmac(secret, content.toByteArray()))) {
                        return "valid";
                    }
                }
            }
            return "bad signature";
        }
        var bodyOnly = headers.getFirst("x-webhook-signature");
        if (bodyOnly != null && bodyOnly.startsWith("sha256=")) {
            var given = HexFormat.of().parseHex(bodyOnly.substring(7));
            for (var secret : secrets) {
                if (MessageDigest.isEqual(given, hmac(secret, body))) {
                    return "valid";
                }
            }
            return "bad signature";
        }
        return "unsigned";
    }

    private static byte[] hmac(String secret, byte[] message) {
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
