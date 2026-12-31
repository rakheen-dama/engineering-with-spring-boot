package com.engineeringwithspringboot.showcase.topk.toptitles.snapshots;

import static java.util.Map.entry;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.topk.toptitles.support.App;
import com.engineeringwithspringboot.showcase.topk.toptitles.support.Contract;
import com.engineeringwithspringboot.showcase.topk.toptitles.support.Redis;
import java.time.Duration;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.JsonNode;

/** contracts/vectors/redis.json, against the scripts in a real Redis. Kafka isn't there, so nobody else writes. */
class ScriptVectorsTest {

    private static final String KEY = "board:today";
    private static final Redis REDIS = Redis.started();
    private static App app;
    private static Snapshots snapshots;

    @BeforeAll
    static void start() {
        app = new App("REDIS_PORT=" + REDIS.port());
        snapshots = app.context.getBean(Snapshots.class);
        await().atMost(Duration.ofSeconds(10)).ignoreExceptions().until(() -> !snapshots.full());
    }

    @AfterAll
    static void stop() {
        app.close();
        REDIS.stop();
    }

    @BeforeEach
    void empty() {
        REDIS.commands().flushall();
    }

    static Stream<Arguments> cases() {
        return Contract.vectors("redis").required("cases").valueStream().map(c -> Arguments.of(c.required("name").asString(), c));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("cases")
    void theVector(String name, JsonNode vector) {
        for (var step : vector.required("steps")) {
            var run = step.required("run").asString();
            long revision = step.path("revision").asLong(0);
            var fill = step.path("fill").asString("");
            boolean done = switch (run) {
                case "keep" -> snapshots.keep(KEY, revision, "{\"revision\":" + revision + "}");
                case "drop" -> snapshots.drop(KEY, revision);
                case "finish" -> snapshots.finish(fill);
                case "begin" -> {
                    snapshots.begin(fill);
                    assertThat(REDIS.commands().ttl("top:fill:" + fill)).isBetween(55L, 60L);
                    yield true;
                }
                case "redis loses its memory" -> {
                    REDIS.commands().flushall();
                    yield false;
                }
                default -> throw new IllegalArgumentException(run);
            };
            assertThat(done).as("%s", step).isEqualTo(step.path("done").asBoolean(false));
        }
        var held = REDIS.commands().hgetall("top:" + KEY);
        if (vector.required("revision").isNull()) {
            assertThat(held).isEmpty();
        } else {
            var revision = vector.required("revision").asString();
            assertThat(held).containsOnly(entry("revision", revision), entry("json", "{\"revision\":" + revision + "}"));
            assertThat(REDIS.commands().ttl("top:" + KEY)).as("it never expires").isEqualTo(-1);
        }
        assertThat(snapshots.full()).isEqualTo(vector.required("full").asBoolean());
    }
}
