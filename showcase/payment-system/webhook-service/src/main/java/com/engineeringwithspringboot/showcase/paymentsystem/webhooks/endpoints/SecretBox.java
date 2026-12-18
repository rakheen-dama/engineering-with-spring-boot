package com.engineeringwithspringboot.showcase.paymentsystem.webhooks.endpoints;

import static java.nio.charset.StandardCharsets.UTF_8;

import com.engineeringwithspringboot.showcase.paymentsystem.webhooks.WebhooksProperties;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.HexFormat;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.stereotype.Component;

/**
 * Endpoints' signing secrets at rest: AES-GCM, a fresh nonce per secret. They can't be hashed, since every attempt is
 * signed with them. The endpoint's id is authenticated with the secret, so a ciphertext moved to another row won't open.
 */
@Component
public class SecretBox {

    public record Sealed(byte[] ciphertext, byte[] nonce) {
    }

    private static final int TAG_BITS = 128;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final SecretKeySpec key;

    SecretBox(WebhooksProperties properties) {
        this.key = key(properties.secretsKey());
    }

    private static SecretKeySpec key(String hex) {
        if (hex == null || !hex.matches("([0-9a-fA-F]{32}){1,2}")) {
            throw new IllegalStateException("webhooks.secrets-key must be 16 or 32 bytes in hex");
        }
        return new SecretKeySpec(HexFormat.of().parseHex(hex), "AES");
    }

    Sealed seal(String secret, String endpointId) {
        var nonce = new byte[12];
        RANDOM.nextBytes(nonce);
        return new Sealed(run(Cipher.ENCRYPT_MODE, secret.getBytes(UTF_8), nonce, endpointId), nonce);
    }

    public String open(Sealed sealed, String endpointId) {
        return new String(run(Cipher.DECRYPT_MODE, sealed.ciphertext(), sealed.nonce(), endpointId), UTF_8);
    }

    private byte[] run(int mode, byte[] input, byte[] nonce, String endpointId) {
        try {
            var cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(mode, key, new GCMParameterSpec(TAG_BITS, nonce));
            cipher.updateAAD(endpointId.getBytes(UTF_8));
            return cipher.doFinal(input);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("endpoint " + endpointId + ": its secret can't be read with this key");
        }
    }
}
