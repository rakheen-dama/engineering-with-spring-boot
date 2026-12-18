package com.engineeringwithspringboot.showcase.paymentsystem.payments.stream;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.paymentsystem.payments.PaymentsProperties;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

class ConnectorConfigTest {

    @Test
    void isTheOneInTheContract() throws IOException {
        var events = Files.readString(Path.of("../contracts/events.md"));
        var json = events.substring(events.indexOf("```json\n{") + 8, events.indexOf("\n```", events.indexOf("```json\n{")));
        var contract = new JsonMapper().readValue(json, new TypeReference<Map<String, String>>() { });

        var ours = ConnectorConfig.of(new PaymentsProperties.ChangeStream(true, true, URI.create("http://connect:8083"), "payments",
                "payments", "payments", 3, (short) 1, Duration.ofSeconds(10), "postgres", 5432, "payments", "payments_cdc",
                Duration.ofSeconds(5)));

        assertThat(ours).isEqualTo(contract);
    }
}
