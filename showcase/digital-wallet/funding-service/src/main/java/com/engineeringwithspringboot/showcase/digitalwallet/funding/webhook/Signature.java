package com.engineeringwithspringboot.showcase.digitalwallet.funding.webhook;

import static java.nio.charset.StandardCharsets.UTF_8;

import com.engineeringwithspringboot.showcase.digitalwallet.funding.FundingProperties;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.regex.Pattern;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * {@code Network-Signature: t=<Unix seconds>,v1=<hex HMAC-SHA256 of "t.body">} (contracts/events.md). There may be several
 * {@code v1}, while the network changes its secret: one that matches is enough.
 */
final class Signature {

    private static final Pattern SECONDS = Pattern.compile("[0-9]{1,12}");

    private final byte[] secret;
    private final long toleranceSeconds;

    Signature(FundingProperties.Webhook settings) {
        this.secret = settings.secret().getBytes(UTF_8);
        this.toleranceSeconds = settings.tolerance().toSeconds();
    }

    boolean valid(String header, byte[] body, Instant now) {
        if (header == null) {
            return false;
        }
        String time = null;
        var signatures = new ArrayList<String>();
        for (var part : header.split(",")) {
            if (part.startsWith("t=")) {
                time = part.substring(2);
            } else if (part.startsWith("v1=")) {
                signatures.add(part.substring(3));
            }
        }
        if (time == null || !recent(time, now)) {
            return false;
        }
        var expected = HexFormat.of().formatHex(hmac(time, body)).getBytes(UTF_8);
        boolean matches = false;
        for (var signature : signatures) {
            matches |= MessageDigest.isEqual(expected, signature.getBytes(UTF_8));
        }
        return matches;
    }

    private boolean recent(String time, Instant now) {
        if (!SECONDS.matcher(time).matches()) {
            return false;
        }
        return Math.abs(now.getEpochSecond() - Long.parseLong(time)) <= toleranceSeconds;
    }

    private byte[] hmac(String time, byte[] body) {
        try {
            var mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret, "HmacSHA256"));
            mac.update((time + ".").getBytes(UTF_8));
            return mac.doFinal(body);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
