package com.engineeringwithspringboot.showcase.paymentsystem.gateway.auth;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

import java.io.File;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** The worked requests of contracts/vectors/request-signature.json, made with another language's crypto. */
class RequestSignatureTest {

    @Test
    void everyWorkedRequestIsSignedAsTheContractSays() {
        var vectors = JsonMapper.shared().readTree(new File("../contracts/vectors/request-signature.json"));
        var secretKey = vectors.get("secretKey").asString();
        assertThat(vectors.get("requests")).hasSizeGreaterThanOrEqualTo(3);

        for (var worked : vectors.get("requests")) {
            var key = worked.get("idempotencyKey");
            var request = new RequestSignature(worked.get("timestamp").asString(), worked.get("nonce").asString(),
                    worked.get("method").asString(), worked.get("target").asString(),
                    key.isNull() ? "" : key.asString(), worked.get("body").asString().getBytes(UTF_8));

            assertThat(request.canonical()).isEqualTo(worked.get("canonicalRequest").asString());
            assertThat(request.sign(secretKey)).isEqualTo(worked.get("signature").asString());
            assertThat(request.matches(worked.get("signature").asString(), secretKey)).isTrue();
            assertThat(request.matches(worked.get("signature").asString(), secretKey + "0")).isFalse();
        }
    }
}
