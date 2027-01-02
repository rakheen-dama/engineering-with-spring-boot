package com.engineeringwithspringboot.showcase.instagram.gateway;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.core.env.StandardEnvironment;

/** A caller token that isn't there must stop the start: Spring would pass on the words "${GATEWAY_TO_...}" instead. */
class TokensTest {

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "too-short", "${ANOTHER_VARIABLE_NOT_SET}"})
    void itDoesNotStartWithout(String token) {
        var settings = new ArrayList<>(List.of("--PORT=0", "--MANAGEMENT_PORT=0", "--server.address=127.0.0.1", "--management.server.address=127.0.0.1",
                "--LOG_FORMAT=", "--management.tracing.export.enabled=false", "--GATEWAY_TO_POST_TOKEN=token-of-post-service",
                "--GATEWAY_TO_FOLLOW_TOKEN=token-of-follow-service", "--GATEWAY_TO_FEED_TOKEN=token-of-feed-service"));
        if (token != null) {
            settings.add("--GATEWAY_TO_PROCESSING_TOKEN=" + token);
        }

        var withoutTheShells = new StandardEnvironment();                  // which may have one
        withoutTheShells.getPropertySources().remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);

        assertThatThrownBy(() -> new SpringApplicationBuilder(GatewayApplication.class).environment(withoutTheShells)
                .properties("spring.config.name=gateway")
                .run(settings.toArray(String[]::new)).close())
                .rootCause().hasMessageContaining("processing-service needs a caller token");
    }
}
