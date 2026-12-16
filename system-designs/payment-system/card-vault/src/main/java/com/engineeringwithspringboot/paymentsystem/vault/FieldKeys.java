package com.engineeringwithspringboot.paymentsystem.vault;

import java.math.BigInteger;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.MGF1ParameterSpec;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import javax.crypto.Cipher;
import javax.crypto.spec.OAEPParameterSpec;
import javax.crypto.spec.PSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Episode 3's encrypted-fields option: an RSA key pair. Browsers encrypt the card fields with the public key
 * (WebCrypto RSA-OAEP, SHA-256) before anything leaves the page, so every hop before the vault carries ciphertext.
 * Only the vault holds the private key.
 */
@Component
public class FieldKeys {

    /**
     * WebCrypto's RSA-OAEP with SHA-256 uses SHA-256 for MGF1 too. Java's "OAEPWithSHA-256AndMGF1Padding" alone
     * would use SHA-1 for MGF1 and fail to decrypt, so the parameters are spelled out.
     */
    private static final OAEPParameterSpec OAEP = new OAEPParameterSpec("SHA-256", "MGF1", MGF1ParameterSpec.SHA256,
            PSource.PSpecified.DEFAULT);

    private final String id;
    private final RSAPublicKey publicKey;
    private final PrivateKey privateKey;

    FieldKeys(JdbcClient jdbc, DataKey dataKey, org.springframework.transaction.support.TransactionTemplate transactions)
            throws GeneralSecurityException {
        record Row(String id, byte[] publicKey, byte[] privateCiphertext, byte[] privateNonce) {
        }
        // Two vault instances starting together would each create a key pair: one creates it, under a lock, the
        // other then reads it.
        var row = transactions.execute(status -> {
            jdbc.sql("SELECT pg_advisory_xact_lock(hashtext('encryption_keys'))").query().singleRow();
            return jdbc.sql("SELECT id, public_key, private_ciphertext, private_nonce FROM encryption_keys ORDER BY created_at DESC LIMIT 1")
                .query(Row.class).optional().orElseGet(() -> {
                    try {
                        var generator = KeyPairGenerator.getInstance("RSA");
                        generator.initialize(2048);
                        var pair = generator.generateKeyPair();
                        var sealed = dataKey.seal(pair.getPrivate().getEncoded());
                        var created = new Row("key_" + System.currentTimeMillis(), pair.getPublic().getEncoded(),
                                sealed.ciphertext(), sealed.nonce());
                        jdbc.sql("INSERT INTO encryption_keys (id, public_key, private_ciphertext, private_nonce) VALUES (?, ?, ?, ?)")
                                .params(created.id(), created.publicKey(), created.privateCiphertext(), created.privateNonce())
                                .update();
                        return created;
                    } catch (GeneralSecurityException e) {
                        throw new IllegalStateException(e);
                    }
                });
        });
        var rsa = KeyFactory.getInstance("RSA");
        this.id = row.id();
        this.publicKey = (RSAPublicKey) rsa.generatePublic(new X509EncodedKeySpec(row.publicKey()));
        this.privateKey = rsa.generatePrivate(new PKCS8EncodedKeySpec(dataKey.open(row.privateCiphertext(), row.privateNonce())));
    }

    /** The public key as a JWK, as WebCrypto's importKey("jwk", ...) takes it. */
    public Map<String, Object> publicJwk() {
        var jwk = new LinkedHashMap<String, Object>();
        jwk.put("kty", "RSA");
        jwk.put("alg", "RSA-OAEP-256");
        jwk.put("use", "enc");
        jwk.put("kid", id);
        jwk.put("n", base64url(publicKey.getModulus()));
        jwk.put("e", base64url(publicKey.getPublicExponent()));
        return jwk;
    }

    public byte[] decrypt(String base64Ciphertext) {
        try {
            var cipher = Cipher.getInstance("RSA/ECB/OAEPPadding");
            cipher.init(Cipher.DECRYPT_MODE, privateKey, OAEP);
            return cipher.doFinal(Base64.getDecoder().decode(base64Ciphertext));
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            throw new BadCard("encrypted card could not be decrypted");
        }
    }

    private static String base64url(BigInteger value) {
        var bytes = value.toByteArray();
        if (bytes.length > 1 && bytes[0] == 0) {            // BigInteger's sign byte is not part of the JWK value
            bytes = java.util.Arrays.copyOfRange(bytes, 1, bytes.length);
        }
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}
