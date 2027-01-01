package com.engineeringwithspringboot.showcase.topk.desks.handingin;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.topk.desks.DesksProperties;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** contracts/vectors/passes.json. */
class PassesTest {

    @Test
    void areTheContracts() throws IOException {
        var vectors = JsonMapper.shared().readTree(Files.readString(Path.of("../contracts/vectors/passes.json")));
        var second = Duration.ofSeconds(1);
        var properties = new DesksProperties(true, URI.create("http://127.0.0.1"), vectors.get("key").asString(), "a-file", 0, second, second,
                second, second, second, second, second);
        var passes = new Passes(properties);

        assertThat(vectors.get("passes")).isNotEmpty().allSatisfy(vector ->
                assertThat(passes.of(vector.get("deskId").asString())).isEqualTo(vector.get("pass").asString()));
        assertThat(properties.toString()).doesNotContain(vectors.get("key").asString());
    }
}
