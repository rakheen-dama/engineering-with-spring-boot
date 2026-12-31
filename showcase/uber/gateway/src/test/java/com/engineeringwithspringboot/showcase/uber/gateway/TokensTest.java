package com.engineeringwithspringboot.showcase.uber.gateway;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.builder.SpringApplicationBuilder;

/** A caller token that isn't there must stop the start: Spring would pass on the words "${GATEWAY_TO_...}" instead. */
class TokensTest {

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "too-short", "${ANOTHER_VARIABLE_NOT_SET}"})
    void itDoesNotStartWithout(String token) {
        assertThatThrownBy(() -> start(true, token)).rootCause().hasMessageContaining("city needs a caller token");
    }

    /** Without the demo nobody goes to the city. */
    @Test
    void whatIsNotUsedIsNotNeeded() {
        assertThatCode(() -> start(false, null)).doesNotThrowAnyException();
    }

    private static void start(boolean demo, String city) {
        var settings = new ArrayList<>(List.of("--PORT=0", "--MANAGEMENT_PORT=0", "--server.address=127.0.0.1", "--management.server.address=127.0.0.1",
                "--LOG_FORMAT=", "--management.tracing.export.enabled=false",
                "--DEMO=" + demo, "--GATEWAY_TO_RIDE_TOKEN=token-ride-service", "--GATEWAY_TO_LOCATION_TOKEN=token-location-service"));
        if (city != null) {
            settings.add("--GATEWAY_TO_CITY_TOKEN=" + city);
        }
        new SpringApplicationBuilder(GatewayApplication.class).properties("spring.config.name=gateway")
                .run(settings.toArray(String[]::new)).close();
    }
}
