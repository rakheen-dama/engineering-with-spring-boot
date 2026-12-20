package com.engineeringwithspringboot.showcase.strava.activity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.strava.activity.support.Api;
import com.engineeringwithspringboot.showcase.strava.activity.support.Containers;
import com.engineeringwithspringboot.showcase.strava.activity.support.Kafka;
import com.engineeringwithspringboot.showcase.strava.activity.support.Postgres;
import com.engineeringwithspringboot.showcase.strava.activity.support.Recording;
import com.engineeringwithspringboot.showcase.strava.activity.support.StorageServer;
import com.engineeringwithspringboot.showcase.strava.activity.support.Together;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** A process of its own with compose's memory settings. It ends by itself at the first OutOfMemoryError. */
class MemoryTest {

    @TempDir
    static Path folder;

    @Test
    void aHundredRequestsWithTheLongestRoutes() throws IOException, InterruptedException {
        Postgres.another("memory");
        int port = Containers.freePort();
        var log = folder.resolve("service.log").toFile();
        var command = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(), "-Xmx256m",
                "-XX:MaxMetaspaceSize=128m", "-XX:ReservedCodeCacheSize=48m", "-Xss512k", "-XX:+ExitOnOutOfMemoryError",
                "-cp", System.getProperty("java.class.path"), ActivityApplication.class.getName())
                .redirectErrorStream(true).redirectOutput(log);
        command.environment().putAll(Map.of("PORT", String.valueOf(port), "MANAGEMENT_PORT", String.valueOf(Containers.freePort()),
                "ACTIVITY_DB_URLS", Postgres.urls("memory"), "ACTIVITY_DB_PASSWORD", Postgres.PASSWORD,
                "KAFKA_BOOTSTRAP_SERVERS", Kafka.shared().address(), "STORAGE_URL", "http://127.0.0.1:" + StorageServer.port(),
                "ACTIVITY_STORAGE_SECRET", StorageServer.SECRET, "GATEWAY_TO_ACTIVITY_TOKEN", Api.GATEWAY, "TRACING_SAMPLING", "0"));
        var service = command.start();
        try {
            var api = new Api(port);
            await().atMost(Duration.ofSeconds(90)).ignoreExceptions().until(() -> !service.isAlive() || api.get(null, "/api/people").status() == 200);
            assertThat(service.isAlive()).as("it started").isTrue();
            api.introduce("ada", "GB");
            var rides = List.of(1, 2, 3, 4, 5, 6, 7, 8, 9, 10).stream()
                    .map(i -> Recording.wild(i, 50_000, Instant.now().minus(Duration.ofHours(100 + i)))).toList();
            var bodies = rides.stream().map(ride -> ride.points(0, 5_000)).toList();

            Together.run(100, i -> {                                                             // every ride's ten chunks
                var ride = rides.get(i / 10);
                return untilTaken(() -> api.points("ada", ride, i % 10 * 5_000, 5_000));
            });
            Together.run(100, i -> untilTaken(() -> api.complete("ada", rides.get(i % 10))));
            for (int round = 0; round < 3; round++) {
                var statuses = Together.run(100, i -> api.statusOfRoute("ada", rides.get(i % 10).id()));
                assertThat(statuses.stream().collect(Collectors.groupingBy(s -> s, Collectors.counting())).keySet()).isSubsetOf(200, 503);
                assertThat(statuses).contains(200);
            }
            var mixed = Together.run(100, i -> i % 2 == 0 ? api.statusOfRoute("ada", rides.get(i % 10).id())
                    : api.put("ada", Api.path("ada", Recording.id(rides.getFirst().start())) + "/points/0", bodies.getFirst()).status());
            assertThat(mixed).containsAnyOf(200, 204).isSubsetOf(200, 204, 503);

            assertThat(service.isAlive()).as("it is still there").isTrue();
            assertThat(rides.getLast().is(api.route("ada", "ada", rides.getLast().id()).ok().body().get("points"))).isTrue();
            assertThat(log).content().doesNotContain("OutOfMemoryError", "unexpected error");
        } finally {
            service.destroy();
            if (!service.waitFor(30, TimeUnit.SECONDS)) {
                service.destroyForcibly();
            }
        }
    }

    /** As a phone does: again after "busy". */
    private static int untilTaken(Supplier<Api.Reply> request) {
        return await().atMost(Duration.ofSeconds(60)).pollInterval(Duration.ofMillis(500))
                .until(() -> request.get().status(), status -> status < 300);
    }
}
