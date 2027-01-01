package com.engineeringwithspringboot.showcase.topk.loaningest.loans;

import com.engineeringwithspringboot.showcase.topk.loaningest.IngestProperties;
import com.engineeringwithspringboot.showcase.topk.loaningest.IngestProperties.Passes;
import com.engineeringwithspringboot.showcase.topk.loaningest.support.Refused;
import com.engineeringwithspringboot.showcase.topk.loaningest.support.Refused.Code;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.Set;
import java.util.regex.Pattern;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.stereotype.Component;

/** Which desk hands in, proved by its pass without a database (contracts/desk-pass.md). */
@Component
public class DeskPasses {

    private static final Pattern HEADER = Pattern.compile("(?i:bearer) ((" + Passes.DESK_ID + ")\\.[A-Za-z0-9_-]+)");
    private static final String ALGORITHM = "HmacSHA256";

    private final SecretKeySpec key;
    private final Set<String> blocked;

    DeskPasses(IngestProperties properties) {
        this.key = new SecretKeySpec(properties.passes().key().getBytes(StandardCharsets.UTF_8), ALGORITHM);
        this.blocked = properties.passes().blocked();
    }

    /** @param header the whole {@code Authorization} header, or null */
    public String deskOf(String header) {
        var given = HEADER.matcher(header == null ? "" : header);
        // Compared as text: decoding would drop two bits of the last letter, and a changed pass would pass.
        if (!given.matches() || !MessageDigest.isEqual(ascii(pass(given.group(2))), ascii(given.group(1)))) {
            throw new Refused(Code.PASS_INVALID);
        }
        if (blocked.contains(given.group(2))) {
            throw new Refused(Code.DESK_BLOCKED);
        }
        return given.group(2);
    }

    private String pass(String deskId) {
        try {
            var mac = Mac.getInstance(ALGORITHM);
            mac.init(key);
            return deskId + "." + Base64.getUrlEncoder().withoutPadding().encodeToString(mac.doFinal(ascii("desk-pass:v1:" + deskId)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private static byte[] ascii(String text) {
        return text.getBytes(StandardCharsets.US_ASCII);
    }
}
