package com.engineeringwithspringboot.showcase.paymentsystem.vault.cards;

import com.engineeringwithspringboot.showcase.paymentsystem.vault.cards.DataKey.Sealed;
import com.engineeringwithspringboot.showcase.paymentsystem.vault.support.Ids;
import java.math.BigInteger;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.MGF1ParameterSpec;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Arrays;
import java.util.Base64;
import java.util.Optional;
import javax.crypto.Cipher;
import javax.crypto.spec.OAEPParameterSpec;
import javax.crypto.spec.PSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The RSA key pair of the card fields. Browsers encrypt a card with the public half before it leaves the page; only this
 * process can open it. With a new data key a new pair is made, since the old private half can't be read any more.
 */
@Component
public class CardKeys {

    /** The public half as WebCrypto's {@code importKey("jwk", ...)} takes it. */
    public record Jwk(String kty, String alg, String use, String kid, String n, String e) {
    }

    /** "OAEPWithSHA-256AndMGF1Padding" alone would use SHA-1 for MGF1, which WebCrypto doesn't: spelled out. */
    private static final OAEPParameterSpec OAEP =
            new OAEPParameterSpec("SHA-256", "MGF1", MGF1ParameterSpec.SHA256, PSource.PSpecified.DEFAULT);

    private record Row(String id, byte[] publicKey, byte[] privateCiphertext, byte[] privateNonce) {
    }

    private final JdbcClient jdbc;
    private final DataKey dataKey;
    private final Jwk jwk;
    private final PrivateKey privateKey;

    CardKeys(JdbcClient jdbc, DataKey dataKey, TransactionTemplate transactions) throws GeneralSecurityException {
        this.jdbc = jdbc;
        this.dataKey = dataKey;
        // Two instances starting together agree on one pair: the first makes it under the lock, the other reads it.
        var row = transactions.execute(status -> {
            jdbc.sql("SELECT pg_advisory_xact_lock(hashtext('encryption_keys'))").query().singleRow();
            return newest().orElseGet(this::create);
        });
        var rsa = KeyFactory.getInstance("RSA");
        var publicKey = (RSAPublicKey) rsa.generatePublic(new X509EncodedKeySpec(row.publicKey()));
        this.jwk = new Jwk("RSA", "RSA-OAEP-256", "enc", row.id(), base64url(publicKey.getModulus()),
                base64url(publicKey.getPublicExponent()));
        this.privateKey = rsa.generatePrivate(new PKCS8EncodedKeySpec(
                dataKey.open(new Sealed(row.privateCiphertext(), row.privateNonce()), row.id())));
    }

    private Optional<Row> newest() {
        return jdbc.sql("""
                SELECT id, public_key, private_ciphertext, private_nonce FROM encryption_keys
                WHERE data_key_id = ? ORDER BY created_at DESC LIMIT 1""")
                .param(dataKey.id()).query(Row.class).optional();
    }

    private Row create() {
        try {
            var generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            var pair = generator.generateKeyPair();
            var id = Ids.next("key_");
            var sealed = dataKey.seal(pair.getPrivate().getEncoded(), id);
            var row = new Row(id, pair.getPublic().getEncoded(), sealed.ciphertext(), sealed.nonce());
            jdbc.sql("""
                    INSERT INTO encryption_keys (id, public_key, private_ciphertext, private_nonce, data_key_id)
                    VALUES (?, ?, ?, ?, ?)""")
                    .params(id, row.publicKey(), row.privateCiphertext(), row.privateNonce(), dataKey.id()).update();
            return row;
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    public Jwk publicKey() {
        return jwk;
    }

    /** Empty when it can't be opened: another key, or not a ciphertext. Why is nobody's business. */
    Optional<byte[]> decrypt(String keyId, String base64) {
        return keyId.equals(jwk.kid()) ? decrypt(privateKey, base64) : Optional.empty();
    }

    static Optional<byte[]> decrypt(PrivateKey key, String base64) {
        try {
            var cipher = Cipher.getInstance("RSA/ECB/OAEPPadding");
            cipher.init(Cipher.DECRYPT_MODE, key, OAEP);
            return Optional.of(cipher.doFinal(Base64.getDecoder().decode(base64)));
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    private static String base64url(BigInteger value) {
        var bytes = value.toByteArray();
        if (bytes.length > 1 && bytes[0] == 0) {            // BigInteger's sign byte isn't part of a JWK value
            bytes = Arrays.copyOfRange(bytes, 1, bytes.length);
        }
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}
