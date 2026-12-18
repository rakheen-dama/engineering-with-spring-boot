package com.engineeringwithspringboot.showcase.paymentsystem.payments.merchants;

import com.engineeringwithspringboot.showcase.paymentsystem.payments.support.Ids;
import com.engineeringwithspringboot.showcase.paymentsystem.payments.support.SecretsCipher;
import com.engineeringwithspringboot.showcase.paymentsystem.payments.support.SecretsCipher.Sealed;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** The merchants and their two keys: the publishable one names a merchant, the secret one signs its requests. */
@Repository
public class Merchants {

    private static final Logger log = LoggerFactory.getLogger(Merchants.class);

    /** The only time the secret key is shown. */
    public record Onboarded(String id, String name, String publishableKey, String secretKey) {
        @Override
        public String toString() {
            return "Onboarded[" + id + "]";
        }
    }

    public record SigningKey(String merchantId, String secretKey) {
        @Override
        public String toString() {
            return "SigningKey[" + merchantId + "]";
        }
    }

    private final JdbcClient jdbc;
    private final SecretsCipher cipher;

    Merchants(JdbcClient jdbc, SecretsCipher cipher) {
        this.jdbc = jdbc;
        this.cipher = cipher;
    }

    public Onboarded onboard(String name) {
        var merchant = new Merchant(Ids.next("m_"), name, "pk_" + Ids.random(24));
        var secretKey = newSecretKey();
        createIfMissing(merchant, secretKey);
        return new Onboarded(merchant.id(), name, merchant.publishableKey(), secretKey);
    }

    static String newSecretKey() {
        return "sk_" + Ids.random(40);
    }

    void createIfMissing(Merchant merchant, String secretKey) {
        var sealed = cipher.seal(merchant.id(), secretKey);
        int created = jdbc.sql("""
                INSERT INTO merchants (id, name, publishable_key, secret_key_ciphertext, secret_key_nonce)
                VALUES (:id, :name, :pk, :ciphertext, :nonce) ON CONFLICT (id) DO NOTHING""")
                .param("id", merchant.id()).param("name", merchant.name()).param("pk", merchant.publishableKey())
                .param("ciphertext", sealed.ciphertext()).param("nonce", sealed.nonce()).update();
        if (created == 1) {
            log.info("merchant created: {}", merchant.id());
        }
    }

    public Optional<Merchant> find(String id) {
        return jdbc.sql("SELECT id, name, publishable_key FROM merchants WHERE id = :id").param("id", id)
                .query(Merchant.class).optional();
    }

    public Optional<SigningKey> signingKey(String publishableKey) {
        return jdbc.sql("""
                SELECT id, secret_key_ciphertext, secret_key_nonce FROM merchants WHERE publishable_key = :pk""")
                .param("pk", publishableKey)
                .query((row, n) -> new SigningKey(row.getString("id"), cipher.open(row.getString("id"),
                        new Sealed(row.getBytes("secret_key_ciphertext"), row.getBytes("secret_key_nonce")))))
                .optional();
    }
}
