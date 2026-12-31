package com.engineeringwithspringboot.showcase.topk.desks.handingin;

import com.engineeringwithspringboot.showcase.topk.desks.DesksProperties;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Base64;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.stereotype.Component;

/** Makes the desks' passes (contracts/desk-pass.md), as an office tool would elsewhere. A pass is written down nowhere. */
@Component
class Passes {

    private final SecretKeySpec key;

    Passes(DesksProperties properties) {
        this.key = new SecretKeySpec(properties.passKey().getBytes(StandardCharsets.UTF_8), "HmacSHA256");
    }

    String of(String deskId) {
        try {
            var mac = Mac.getInstance("HmacSHA256");
            mac.init(key);
            var proof = mac.doFinal(("desk-pass:v1:" + deskId).getBytes(StandardCharsets.UTF_8));
            return deskId + "." + Base64.getUrlEncoder().withoutPadding().encodeToString(proof);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
