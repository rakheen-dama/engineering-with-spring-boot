package com.engineeringwithspringboot.showcase.strava.activity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.strava.activity.support.ActivityTest;
import com.engineeringwithspringboot.showcase.strava.activity.support.Api;
import com.engineeringwithspringboot.showcase.strava.activity.support.Postgres;
import com.engineeringwithspringboot.showcase.strava.activity.support.Recording;
import com.engineeringwithspringboot.showcase.strava.activity.support.Together;
import com.engineeringwithspringboot.showcase.strava.activity.support.Wire;
import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalManagementPort;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.client.RestClient;

/**
 * Postgres lets nobody in, or stands still with every connection open. Whatever is asked, however many shards it takes, the
 * answer is an honest 503 before the gateway gives up after 5 s.
 */
@ExtendWith(OutputCaptureExtension.class)
@DirtiesContext
class OutagesTest extends ActivityTest {

    private static final Wire WIRE = new Wire(Postgres.host(), Postgres.port());

    @DynamicPropertySource
    static void own(DynamicPropertyRegistry registry) {
        Postgres.another("away");
        registry.add("activity.database.urls", () -> Postgres.urls("away", WIRE.port()));
    }

    @AfterAll
    static void close() throws IOException {
        WIRE.close();
    }

    @LocalManagementPort
    int managementPort;

    private final List<Supplier<Api.Reply>> requests = new ArrayList<>();

    private void everythingThereIsToAsk() {
        var ada = athlete();
        for (int i = 0; i < 6; i++) {
            api.friends(ada, athlete());
        }
        var run = Recording.run(1, 100, hoursAgo(3));
        api.save(ada, run);
        var next = Recording.run(2, 100, hoursAgo(2));
        api.points(ada, next, 0, 100).ok();
        requests.addAll(List.of(() -> api.get(null, "/api/people"), () -> api.get(ada, "/api/feed"), () -> api.get(ada, "/api/friends"),
                () -> api.get(ada, "/api/athletes?ids=ada,ben,cleo,dunja"), () -> api.activity(ada, ada, run.id()),
                () -> api.route(ada, ada, run.id()), () -> api.points(ada, next, 0, 100), () -> api.complete(ada, next),
                () -> api.patch(ada, Api.path(ada, run.id()), "{\"type\":\"RIDE\"}"),
                () -> api.put(ada, "/api/athletes/" + ada, "{\"name\":\"Ada\",\"country\":\"GB\"}")));
    }

    private void everyAnswerIsA503InTime() {
        Together.run(requests.size() * 3, i -> {
            long began = System.nanoTime();
            var answer = requests.get(i % requests.size()).get();
            assertThat(Duration.ofNanos(System.nanoTime() - began)).as("request %d", i % requests.size()).isLessThan(Duration.ofSeconds(5));
            answer.isProblem(503, answer.code().equals("busy") ? "busy" : "database-unavailable");
            return answer.code();
        }).stream().filter("database-unavailable"::equals).findFirst().orElseThrow();
    }

    private String readiness() {
        return RestClient.create("http://127.0.0.1:" + managementPort).get().uri("/actuator/health/readiness").retrieve()
                .onStatus(status -> true, (request, response) -> { }).body(String.class);
    }

    @Test
    void awayThenFrozen(CapturedOutput output) {
        everythingThereIsToAsk();
        assertThat(readiness()).contains("\"status\":\"UP\"");

        for (int i = 0; i < 4; i++) {
            Postgres.admin("ALTER DATABASE away_" + i + " ALLOW_CONNECTIONS false",
                    "SELECT pg_terminate_backend(pid) FROM pg_stat_activity WHERE datname = 'away_" + i + "'");
        }
        try {
            everyAnswerIsA503InTime();
            assertThat(readiness()).doesNotContain("\"status\":\"UP\"");
            await().atMost(Duration.ofSeconds(20)).until(() -> lines(output, "isn't answering") == 4);
        } finally {
            for (int i = 0; i < 4; i++) {
                Postgres.admin("ALTER DATABASE away_" + i + " ALLOW_CONNECTIONS true");
            }
        }
        await().atMost(Duration.ofSeconds(30)).until(() -> lines(output, "is back") == 4);
        requests.forEach(request -> request.get().ok());
        assertThat(lines(output, "isn't answering")).as("one line for each shard, however many asked").isEqualTo(4);
        assertThat(output.getAll()).doesNotContain("unexpected error", "Failed to validate connection", "\tat ");

        WIRE.freeze();                                                                            // for good: the last thing this test does
        everyAnswerIsA503InTime();
    }

    private static int lines(CapturedOutput output, String text) {
        return (int) output.getAll().lines().filter(line -> line.contains("database of shard") && line.contains(text)).count();
    }
}
