package com.engineeringwithspringboot.showcase.digitalwallet.funding.webhook;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.digitalwallet.funding.FundingProperties;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.support.Api;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.stream.Stream;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;
import tools.jackson.databind.json.JsonMapper;

/** contracts/vectors/network-signature.json */
class SignatureTest {

    /** Whichever of them is the new one. */
    @Test
    void theFirstOfTwoMayBeTheOneThatMatches() {
        var signature = new Signature(new FundingProperties.Webhook(Api.SECRET, Duration.ofMinutes(5), Duration.ofDays(30)));
        var now = Instant.now();
        var header = Api.sign(Api.SECRET, now.getEpochSecond(), "{}");
        var other = Api.sign("another", now.getEpochSecond(), "{}").replaceFirst("t=[0-9]+,", "");
        assertThat(signature.valid(header + "," + other, "{}".getBytes(UTF_8), now)).isTrue();
        assertThat(signature.valid(header.replaceFirst("v1=.*", other), "{}".getBytes(UTF_8), now)).isFalse();
    }

    @TestFactory
    Stream<DynamicTest> everyVector() throws IOException {
        var vectors = JsonMapper.builder().build()
                .readTree(Files.readString(Path.of("../contracts/vectors/network-signature.json")));
        var signature = new Signature(new FundingProperties.Webhook(vectors.required("secret").asString(),
                Duration.ofMinutes(5), Duration.ofDays(30)));
        var body = vectors.required("body").asString().getBytes(UTF_8);
        return vectors.required("cases").valueStream().map(c -> DynamicTest.dynamicTest(c.required("name").asString(),
                () -> assertThat(signature.valid(c.required("header").asString(), body,
                        Instant.ofEpochSecond(c.required("now").asLong()))).isEqualTo(c.required("valid").asBoolean())));
    }
}
