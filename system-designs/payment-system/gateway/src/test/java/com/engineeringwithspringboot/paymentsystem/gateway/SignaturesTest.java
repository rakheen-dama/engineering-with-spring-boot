package com.engineeringwithspringboot.paymentsystem.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

/**
 * The signing scheme against a vector computed outside Java (Python's hmac and hashlib): the gateway, the merchant
 * stand-in, the system tests and the k6 script each implement it, and must agree byte for byte
 * (contracts/request-signing.md).
 */
class SignaturesTest {

    @Test
    void signsTheCanonicalRequest() {
        var body = "{\"amount\":2499,\"currency\":\"usd\"}".getBytes(StandardCharsets.UTF_8);

        var signature = MerchantAuth.Signatures.sign("sk_test_vector", "1765900000", "n-1", "POST",
                "/v1/payment-intents", body);

        assertThat(signature).isEqualTo("9b8d8e9af356359f4d74cd47d93650a82669e03ca6a5c0a1388ae2a9c745bbb1");
    }
}
