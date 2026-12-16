package com.engineeringwithspringboot.paymentsystem.vault;

import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.stereotype.Component;

/** AES-256-GCM with the vault's data key: what card numbers (and the private key) are stored under. */
@Component
public class DataKey {

    public record Sealed(byte[] ciphertext, byte[] nonce) {
    }

    private final SecretKeySpec key;
    private final SecureRandom random = new SecureRandom();

    DataKey(VaultProperties properties) {
        var bytes = Base64.getDecoder().decode(properties.dataKey());
        if (bytes.length != 32) {
            throw new IllegalStateException("vault.data-key must be 32 bytes, base64");
        }
        this.key = new SecretKeySpec(bytes, "AES");
    }

    public Sealed seal(byte[] plaintext) {
        try {
            var nonce = new byte[12];
            random.nextBytes(nonce);
            var cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(128, nonce));
            return new Sealed(cipher.doFinal(plaintext), nonce);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    public byte[] open(byte[] ciphertext, byte[] nonce) {
        try {
            var cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, nonce));
            return cipher.doFinal(ciphertext);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
