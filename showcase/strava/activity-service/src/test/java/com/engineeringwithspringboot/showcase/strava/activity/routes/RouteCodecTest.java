package com.engineeringwithspringboot.showcase.strava.activity.routes;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import com.engineeringwithspringboot.showcase.strava.activity.support.Recording;
import tools.jackson.databind.json.JsonMapper;

class RouteCodecTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Instant START = Instant.parse("2026-12-01T07:00:00Z");

    private static Points points(Recording r) {
        return new Points(r.lat(), r.lon(), r.at());
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 1, 2, 3, 361, 50_000})
    void comesBackAsItWas(int size) {
        for (var recording : new Recording[] {Recording.run(1, size, START), Recording.wild(2, size, START)}) {
            var back = RouteCodec.decode(RouteCodec.encode(points(recording)));
            assertThat(back.lat()).isEqualTo(recording.lat());
            assertThat(back.lon()).isEqualTo(recording.lon());
            assertThat(back.at()).isEqualTo(recording.at());
        }
    }

    @Test
    void aPointOfARunTakesAFewBytes() {
        assertThat(RouteCodec.encode(points(Recording.run(3, 600, START))).length / 600.0).isLessThan(6);
    }

    /** Unpacked while it is written: the same JSON as the points themselves. */
    @Test
    void aPackedRouteReadsAsItsPoints() {
        var recording = Recording.wild(4, 1_000, START);
        var json = JSON.writeValueAsString(new PackedRoute(RouteCodec.encode(points(recording))));
        assertThat(recording.is(JSON.readTree(json))).isTrue();
        assertThat(JSON.writeValueAsString(new PackedRoute(RouteCodec.encode(points(Recording.run(5, 0, START))))))
                .isEqualTo("{\"lat\":[],\"lon\":[],\"at\":[]}");
    }
}
