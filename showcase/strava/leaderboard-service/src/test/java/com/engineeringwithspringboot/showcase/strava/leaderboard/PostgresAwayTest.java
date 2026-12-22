package com.engineeringwithspringboot.showcase.strava.leaderboard;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.strava.leaderboard.support.Api;
import com.engineeringwithspringboot.showcase.strava.leaderboard.support.BoardTest;
import com.engineeringwithspringboot.showcase.strava.leaderboard.support.Postgres;
import com.engineeringwithspringboot.showcase.strava.leaderboard.support.Redis;
import java.time.Duration;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** Postgres lets nobody in. Boards are read on, events wait, and a Redis that forgets now stays "being rebuilt". */
@ExtendWith(OutputCaptureExtension.class)
@DirtiesContext
class PostgresAwayTest extends BoardTest {

    private static final Redis REDIS = Redis.notStarted();
    private static String database;

    @DynamicPropertySource
    static void own(DynamicPropertyRegistry registry) {
        REDIS.start();
        database = own(registry, REDIS::port);
    }

    @AfterAll
    static void stop() {
        REDIS.stop();
    }

    @Override
    protected Redis redis() {
        return REDIS;
    }

    @Override
    protected String database() {
        return database;
    }

    @Test
    void eventsWaitAndBoardsAreRead(CapturedOutput output) throws Exception {
        awaitBuilt();
        send(activity("ada", "GB", "RUN", 0, 500));
        awaitApplied();
        try (var _ = Postgres.away(database)) {
            send(activity("ada", "GB", "RUN", 0, 300));
            kafka().send(topic, "ada", "{\"activityId\":\"Secret Name\"}");
            send(activity("ben", "GB", "RUN", 0, 200));
            await("it is noticed").atMost(Duration.ofSeconds(20)).until(() -> output.getAll().contains("Postgres isn't answering"));
            for (var window : new String[] {"day", "week", "month", "all-time"}) {
                assertThat(places(board("ada", "RUN", "GB", window, 10))).containsExactly(new Place(1, "ada", 500));
            }
            assertThat(ready()).isFalse();
            assertThat(new Api(managementPort).get(null, "/actuator/health/liveness").status()).isEqualTo(200);
            REDIS.commands().flushall();
            isProblem(board("ada", "RUN", "GB", "all-time", 10), 503, "being-rebuilt");
        }
        awaitApplied();
        awaitBuilt();
        assertThat(places(board("ada", "RUN", "GB", "all-time", 10))).containsExactly(new Place(1, "ada", 800), new Place(2, "ben", 200));
        boardsAreTrue("world", "GB");
        await().atMost(Duration.ofSeconds(20)).until(() -> output.getAll().contains("Postgres is back"));
        assertThat(output.getAll().split("Postgres isn't answering", -1)).as("one line when it goes").hasSize(2);
        assertThat(output.getAll().split("Postgres is back", -1)).as("one when it is back").hasSize(2);
        assertThat(output.getAll()).contains("can't be read and is skipped").doesNotContain("Secret Name", Postgres.PASSWORD);
    }
}
