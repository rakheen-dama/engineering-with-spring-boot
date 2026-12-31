package com.engineeringwithspringboot.showcase.topk.loaningest.support;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Base64;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/** Makes passes as an office tool would (contracts/desk-pass.md), with the tests' key, which is the vectors'. */
public final class Passes {

    public static final String KEY = "test-key-0123456789abcdef0123456789abcdef";

    private Passes() {
    }

    public static String of(String deskId) {
        try {
            var mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(KEY.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return deskId + "." + Base64.getUrlEncoder().withoutPadding()
                    .encodeToString(mac.doFinal(("desk-pass:v1:" + deskId).getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
