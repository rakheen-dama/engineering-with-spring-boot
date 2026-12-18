package com.engineeringwithspringboot.showcase.paymentsystem.webhooks.deliveries;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class SignatureTest {

    @Test
    void agreesWithTheContractsWorkedExample() {
        var vector = JsonMapper.shared().readTree(Path.of("../contracts/vectors/webhook-signature.json"));
        assertThat(Signature.header(vector.path("secret").asString(), Instant.ofEpochSecond(vector.path("timestamp").asLong()),
                vector.path("body").asString().getBytes(UTF_8)))
                .isEqualTo(vector.path("headers").path("Copperbell-Signature").asString());
    }
}
