package com.engineeringwithspringboot.showcase.digitalwallet.outside.events;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class SignatureTest {

    @Test
    void itIsTheContractsWorkedExample() {
        var vector = JsonMapper.builder().build().readTree(Path.of("../contracts/vectors/network-signature.json"));
        assertThat(Signature.of(vector.path("secret").asString(), Instant.ofEpochSecond(vector.path("timestamp").asLong()),
                vector.path("body").asString().getBytes(UTF_8)))
                .isEqualTo(vector.path("cases").get(0).path("header").asString());
    }
}
