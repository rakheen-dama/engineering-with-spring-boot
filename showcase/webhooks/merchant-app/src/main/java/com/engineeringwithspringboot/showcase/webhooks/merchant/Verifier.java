package com.engineeringwithspringboot.showcase.webhooks.merchant;

import static java.nio.charset.StandardCharsets.UTF_8;

import java.io.ByteArrayOutputStream;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Clock;
import java.util.Base64;
import java.util.List;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;

/**
 * Checks that a webhook came from the platform, as Standard Webhooks 1.0 says a receiver should: any {@code v1}
 * signature over {@code id.timestamp.body} with any of the hook's secrets (several during a rotation), and a
 * timestamp within the tolerance (replay protection). Over the raw body bytes: parsing and re-serialising the JSON
 * first would change them. Comparisons are constant-time.
 */
@Component
class Verifier {

    private final MerchantProperties properties;
    private final Clock clock = Clock.systemUTC();

    Verifier(MerchantProperties properties) {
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
        var signatures = headers.getFirst("webhook-signature");
        if (signatures == null) {
            return "unsigned";
        }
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
        for (var signature : signatures.split(" ")) {
            if (!signature.startsWith("v1,")) {
                continue;
            }
            byte[] given;
            try {
                given = Base64.getDecoder().decode(signature.substring(3));
            } catch (IllegalArgumentException e) {
                continue;                                   // a malformed signature; another may still match
            }
            for (var secret : secrets) {
                byte[] expected;
                try {
                    expected = hmac(secret, content.toByteArray());
                } catch (IllegalArgumentException e) {
                    continue;                               // a key that doesn't decode can't sign; try the others
                }
                if (MessageDigest.isEqual(given, expected)) {
                    return "valid";
                }
            }
        }
        return "bad signature";
    }

    static byte[] hmac(String secret, byte[] message) {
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
