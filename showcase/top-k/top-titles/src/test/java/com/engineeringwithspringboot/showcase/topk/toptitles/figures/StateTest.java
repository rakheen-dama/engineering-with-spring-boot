package com.engineeringwithspringboot.showcase.topk.toptitles.figures;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.topk.toptitles.support.Contract;
import java.time.Instant;
import java.util.Locale;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.JsonNode;

/** contracts/vectors/freshness.json; the lines are the page's. */
class StateTest {

    static Stream<Arguments> cases() {
        return Contract.vectors("freshness").required("cases").valueStream().map(c -> Arguments.of(c.required("name").asString(), c));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("cases")
    void theVector(String name, JsonNode vector) {
        var state = State.at(time(vector, "serverTime"), time(vector, "computedAt"), time(vector, "countedUpTo"));
        assertThat(state.name().toLowerCase(Locale.ROOT).replace('_', '-')).isEqualTo(vector.required("state").asString());
    }

    private static Instant time(JsonNode vector, String field) {
        return Instant.parse(vector.required(field).asString());
    }
}
