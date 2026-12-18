package com.engineeringwithspringboot.showcase.paymentsystem.payments.merchants;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.paymentsystem.payments.support.PaymentsTest;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class MerchantsTest extends PaymentsTest {

    @Autowired
    private SeededMerchants seeded;

    @Test
    void aMerchantsSecretKeyIsShownOnceAndStoredEncrypted() {
        var onboarded = api.post("/operator/merchants", null, "{\"name\":\"Paper Boats\"}", null);

        assertThat(onboarded.status()).isEqualTo(201);
        var id = onboarded.get("/id");
        var secret = onboarded.get("/secretKey");
        assertThat(secret).startsWith("sk_").hasSizeGreaterThan(40);

        var signing = api.get("/internal/signing-keys/" + onboarded.get("/publishableKey"), null);
        assertThat(signing.get("/merchantId")).isEqualTo(id);
        assertThat(signing.get("/secretKey")).isEqualTo(secret);

        var row = jdbc.sql("SELECT to_jsonb(m)::text || encode(secret_key_ciphertext, 'escape') FROM merchants m WHERE id = :id")
                .param("id", id).query(String.class).single();
        assertThat(row).contains("Paper Boats").doesNotContain(secret);
        assertThat(jdbc.sql("SELECT secret_key_ciphertext FROM merchants WHERE id = :id").param("id", id)
                .query(byte[].class).single()).isNotEqualTo(secret.getBytes(StandardCharsets.UTF_8));

        var developers = api.get("/dashboard/developers", id);
        assertThat(developers.get("/name")).isEqualTo("Paper Boats");
        assertThat(developers.get("/publishableKey")).isEqualTo(onboarded.get("/publishableKey"));
        assertThat(developers.text()).doesNotContain(secret);
        assertThat(api.get("/internal/signing-keys/pk_nobody", null).status()).isEqualTo(404);
        assertThat(api.post("/operator/merchants", null, "{\"name\":\" \"}", null).status()).isEqualTo(400);
    }

    @Test
    void theDemoMerchantsAreSeededOnce() {
        var other = merchants.find("m_other").orElseThrow();

        seeded.run(null);

        var shop = merchants.signingKey("pk_test_demo00000000000000000000").orElseThrow();
        assertThat(shop.merchantId()).isEqualTo("m_demo");
        assertThat(shop.secretKey()).isEqualTo(SHOP_SECRET);
        assertThat(merchants.find("m_demo").orElseThrow().name()).isEqualTo("Demo Mugs");
        assertThat(merchants.find("m_other")).as("its keys aren't made anew").contains(other);
        assertThat(merchants.signingKey(other.publishableKey()).orElseThrow().secretKey()).startsWith("sk_");
    }
}
