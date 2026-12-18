package com.engineeringwithspringboot.showcase.paymentsystem.payments.support;

import com.engineeringwithspringboot.showcase.paymentsystem.payments.PaymentsProperties;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.HexFormat;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.stereotype.Component;

/**
 * Encrypts what must be readable again (merchants' signing keys): AES-GCM, a fresh nonce per value. Each value is
 * bound to its owner, so a ciphertext copied into another merchant's row doesn't open.
 */
@Component
public class SecretsCipher {

    public record Sealed(byte[] ciphertext, byte[] nonce) {
    }

    private static final int NONCE_BYTES = 12;
    private static final int TAG_BITS = 128;

    private final SecureRandom random = new SecureRandom();
    private final SecretKeySpec key;

    SecretsCipher(PaymentsProperties properties) {
        this.key = key(properties.secretsKey());
    }

    /** Never says what was configured: the message ends up in a log. */
    static SecretKeySpec key(String hex) {
        byte[] bytes;
        try {
            bytes = HexFormat.of().parseHex(hex == null ? "" : hex);
        } catch (IllegalArgumentException e) {
            bytes = new byte[0];
        }
        if (bytes.length != 16 && bytes.length != 32) {
            throw new IllegalStateException("payments.secrets-key must be 16 or 32 bytes in hex");
        }
        return new SecretKeySpec(bytes, "AES");
    }

    public Sealed seal(String owner, String secret) {
        var nonce = new byte[NONCE_BYTES];
        random.nextBytes(nonce);
        return new Sealed(run(Cipher.ENCRYPT_MODE, owner, nonce, secret.getBytes(StandardCharsets.UTF_8)), nonce);
    }

    public String open(String owner, Sealed sealed) {
        return new String(run(Cipher.DECRYPT_MODE, owner, sealed.nonce(), sealed.ciphertext()), StandardCharsets.UTF_8);
    }

    private byte[] run(int mode, String owner, byte[] nonce, byte[] input) {
        try {
            var cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(mode, key, new GCMParameterSpec(TAG_BITS, nonce));
            cipher.updateAAD(owner.getBytes(StandardCharsets.UTF_8));
            return cipher.doFinal(input);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("a merchant's signing key can't be "
                    + (mode == Cipher.ENCRYPT_MODE ? "encrypted" : "decrypted"), e);
        }
    }
}
