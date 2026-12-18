package com.engineeringwithspringboot.showcase.paymentsystem.vault.cards;

import com.engineeringwithspringboot.showcase.paymentsystem.vault.VaultProperties;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.HexFormat;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.stereotype.Component;

/**
 * AES-GCM with the vault's data key: card numbers and the private key are stored under it. Each ciphertext is bound to
 * the id of its row, so it opens in no other row. The key's own id is stored beside it, for when the key is changed.
 */
@Component
class DataKey {

    record Sealed(byte[] ciphertext, byte[] nonce) {
    }

    private final SecretKeySpec key;
    private final String id;
    private final SecureRandom random = new SecureRandom();

    DataKey(VaultProperties properties) {
        this.key = new SecretKeySpec(parse(properties.dataKey()), "AES");
        this.id = "dk_" + fingerprint(key.getEncoded());
    }

    private static byte[] parse(String hex) {
        if (hex == null || !hex.matches("([0-9a-fA-F]{32}){1,2}")) {
            throw new IllegalStateException("vault.data-key must be 16 or 32 bytes in hex");
        }
        return HexFormat.of().parseHex(hex);
    }

    private static String fingerprint(byte[] key) {
        try {
            var hash = MessageDigest.getInstance("SHA-256");
            hash.update("copperbell data key id".getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(Arrays.copyOf(hash.digest(key), 6));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    String id() {
        return id;
    }

    Sealed seal(byte[] plaintext, String rowId) {
        var nonce = new byte[12];
        random.nextBytes(nonce);
        return new Sealed(run(Cipher.ENCRYPT_MODE, plaintext, nonce, rowId), nonce);
    }

    byte[] open(Sealed sealed, String rowId) {
        return run(Cipher.DECRYPT_MODE, sealed.ciphertext(), sealed.nonce(), rowId);
    }

    private byte[] run(int mode, byte[] input, byte[] nonce, String rowId) {
        try {
            var cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(mode, key, new GCMParameterSpec(128, nonce));
            cipher.updateAAD(rowId.getBytes(StandardCharsets.UTF_8));
            return cipher.doFinal(input);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("the data key doesn't open " + rowId, e);
        }
    }
}
