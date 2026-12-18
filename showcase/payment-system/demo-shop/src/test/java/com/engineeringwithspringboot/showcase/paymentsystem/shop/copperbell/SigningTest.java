package com.engineeringwithspringboot.showcase.paymentsystem.shop.copperbell;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Against the contracts' worked examples. */
class SigningTest {

    @Test
    void signsRequestsAsTheVectorsDo() throws Exception {
        var vectors = vector("request-signature");
        assertThat(vectors.get("requests")).hasSize(3).allSatisfy(v -> assertThat(Signing.request(
                text(vectors, "secretKey"), text(v, "timestamp"), text(v, "nonce"), text(v, "method"), text(v, "target"),
                text(v, "idempotencyKey"), text(v, "body").getBytes(StandardCharsets.UTF_8))).isEqualTo(text(v, "signature")));
    }

    @Test
    void checksWebhooksAsTheVectorDoes() throws Exception {
        var v = vector("webhook-signature");
        var signature = Signing.webhook(text(v, "secret"), v.get("timestamp").asString(),
                text(v, "body").getBytes(StandardCharsets.UTF_8));
        assertThat("t=" + v.get("timestamp").asString() + ",v1=" + signature)
                .isEqualTo(text(v.get("headers"), "Copperbell-Signature"));
    }

    private static JsonNode vector(String name) throws Exception {
        return JsonMapper.builder().build().readTree(Files.readString(Path.of("../contracts/vectors/" + name + ".json")));
    }

    private static String text(JsonNode node, String field) {
        return node.required(field).asStringOpt().orElse(null);
    }
}
