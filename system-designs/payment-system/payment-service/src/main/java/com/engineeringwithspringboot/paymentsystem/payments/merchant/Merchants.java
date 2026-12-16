package com.engineeringwithspringboot.paymentsystem.payments.merchant;

import com.engineeringwithspringboot.paymentsystem.payments.Ids;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class Merchants {

    private final JdbcClient jdbc;

    Merchants(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Merchant create(String name) {
        return insert(new Merchant(Ids.next("m_"), name, "pk_test_" + Ids.random(24), "sk_test_" + Ids.random(32)));
    }

    /** Creates the merchant unless one with its id exists (the demo merchant, created at every startup). */
    public Merchant insert(Merchant merchant) {
        jdbc.sql("""
                INSERT INTO merchants (id, name, publishable_key, secret_key, secret_key_sha256)
                VALUES (:id, :name, :pk, :sk, :hash) ON CONFLICT (id) DO NOTHING""")
                .param("id", merchant.id()).param("name", merchant.name())
                .param("pk", merchant.publishableKey()).param("sk", merchant.secretKey())
                .param("hash", Ids.sha256(merchant.secretKey()))
                .update();
        return merchant;
    }

    /** The merchant whose secret key hashes to {@code sha256}: an API-key login (episode 2's api-key option). */
    public Optional<Merchant> bySecretKeyHash(String sha256) {
        return jdbc.sql("SELECT id, name, publishable_key, secret_key FROM merchants WHERE secret_key_sha256 = ?")
                .param(sha256).query(Merchant.class).optional();
    }

    public Optional<Merchant> byPublishableKey(String publishableKey) {
        return jdbc.sql("SELECT id, name, publishable_key, secret_key FROM merchants WHERE publishable_key = ?")
                .param(publishableKey).query(Merchant.class).optional();
    }
}
