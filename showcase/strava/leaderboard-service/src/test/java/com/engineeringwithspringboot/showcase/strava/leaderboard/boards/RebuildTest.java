package com.engineeringwithspringboot.showcase.strava.leaderboard.boards;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.strava.leaderboard.LeaderboardApplication;
import com.engineeringwithspringboot.showcase.strava.leaderboard.support.Api;
import com.engineeringwithspringboot.showcase.strava.leaderboard.support.BoardTest;
import com.engineeringwithspringboot.showcase.strava.leaderboard.support.Postgres;
import com.engineeringwithspringboot.showcase.strava.leaderboard.support.Redis;
import com.engineeringwithspringboot.showcase.strava.leaderboard.support.Together;
import com.engineeringwithspringboot.showcase.strava.leaderboard.support.Wire;
import java.io.IOException;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** Redis loses its memory, at the worst moments. A board is whole or it is 503, and whole is what Postgres says. */
@ExtendWith(OutputCaptureExtension.class)
@DirtiesContext
class RebuildTest extends BoardTest {

    private static final String[] REGIONS = {"world", "GB", "NO"};
    private static final Redis REDIS = Redis.notStarted();
    private static Wire wire;
    private static String database;

    @DynamicPropertySource
    static void own(DynamicPropertyRegistry registry) {
        REDIS.start();
        wire = new Wire(REDIS.port());
        database = own(registry, wire::port);
    }

    @AfterAll
    static void stop() throws IOException {
        wire.close();
        REDIS.stop();
    }

    @Autowired
    ConfigurableEnvironment environment;

    @Override
    protected Redis redis() {
        return REDIS;
    }

    @Override
    protected String database() {
        return database;
    }

    @BeforeEach
    void someActivities() {
        awaitBuilt();
        for (int i = 0; i < 12; i++) {
            send(activity(somebody("a"), i % 2 == 0 ? "GB" : "NO", i % 3 == 0 ? "RUN" : "RIDE", i * 3, 100 + i));
        }
        awaitApplied();
    }

    @Test
    void killedAndStartedAgainEmptyWhileEventsArrive(CapturedOutput output) {
        var corrected = send(activity(somebody("ada"), "GB", "RUN", 0, 5_000));
        awaitApplied();
        var before = truth("RUN", "GB", "all-time");
        var after = before.stream().filter(p -> !p.athlete().equals(corrected.athlete()))
                .map(p -> new Place(p.rank() - 1, p.athlete(), p.metres())).toList();     // theirs was the first
        REDIS.kill();
        send(corrected.as("RIDE"));                                             // has to wait until Redis is back
        await("it is noticed").atMost(Duration.ofSeconds(10))
                .until(() -> board("nobody", "RUN", "GB", "all-time", 10).code().equals("leaderboards-unavailable"));
        assertThat(ready()).isFalse();

        REDIS.start();
        await("whole again").atMost(Duration.ofSeconds(30)).pollInterval(Duration.ofMillis(10)).until(() -> {
            var reply = board("nobody", "RUN", "GB", "all-time", 100);
            if (reply.status() != 200) {
                assertThat(reply.code()).isIn("leaderboards-unavailable", "being-rebuilt");
                return false;
            }
            assertThat(places(reply)).as("the first board served is whole")
                    .isIn(before, after);
            return true;
        });
        awaitApplied();
        boardsAreTrue(REGIONS);
        assertThat(metres("RUN", "GB", corrected.athlete())).isZero();
        assertThat(output.getAll().split("Redis isn't answering", -1)).as("one line when it goes").hasSize(2);
        assertThat(output.getAll().split("Redis is back", -1)).as("one when it is back").hasSize(2);
        assertThat(output.getAll()).doesNotContain(Redis.PASSWORD);
    }

    /** The all-time boards are written, then everything is gone, then come the boards of the days. */
    @Test
    void lostBetweenTwoPartsOfTheRebuild(CapturedOutput output) {
        wire.before("board:day:", () -> REDIS.commands().flushall());
        firstBoardAfterALossIsWhole();
        assertThat(output.getAll()).contains("Redis lost its memory while the leaderboards were rebuilt: again");
    }

    /** Everything is written, and gone right before the mark. */
    @Test
    void lostBeforeTheMark(CapturedOutput output) {
        wire.before("the token went with the first boards", () -> REDIS.commands().flushall());
        firstBoardAfterALossIsWhole();
        assertThat(output.getAll()).contains("Redis lost its memory while the leaderboards were rebuilt: again");
    }

    private void firstBoardAfterALossIsWhole() {
        var expected = truths();
        REDIS.commands().flushall();
        await("a whole board").atMost(Duration.ofSeconds(30)).pollInterval(Duration.ofMillis(5)).until(() -> {
            var reply = board("nobody", "RIDE", "world", "all-time", 100);
            if (reply.status() == 200) {
                assertThat(places(reply)).isEqualTo(expected.get("RIDE world all-time"));
            } else {
                isProblem(reply, 503, "being-rebuilt");
            }
            return reply.status() == 200;
        });
        assertThat(wire.happened()).isTrue();
        boardsAreTrue(REGIONS);
    }

    /** The rebuild has begun and is held before it reads. An event that comes now waits for it, and then counts. */
    @Test
    void anEventDuringTheRebuild() throws SQLException {
        var late = activity(somebody("late"), "GB", "RIDE", 1, 7_777);
        try (var latch = Postgres.connect(database); var statement = latch.createStatement()) {
            latch.setAutoCommit(false);
            statement.execute("LOCK TABLE efforts IN ACCESS EXCLUSIVE MODE");
            REDIS.commands().flushall();
            await("the rebuild has begun").atMost(Duration.ofSeconds(20)).until(() -> REDIS.commands().exists("board:building") == 1);
            send(late);
            isProblem(board("nobody", "RIDE", "GB", "all-time", 10), 503, "being-rebuilt");
            REDIS.kill();                                                        // and it starts empty, while the rebuild goes on
            REDIS.start();
            latch.rollback();
        }
        awaitApplied();
        awaitBuilt();
        assertThat(metres("RIDE", "GB", late.athlete())).isEqualTo(7_777);
        boardsAreTrue(REGIONS);
    }

    @Test
    void twoInstances() {
        var arguments = new ArrayList<>(List.of("--spring.config.name=leaderboard-service", "--server.port=0",
                "--management.server.port=0", "--LOG_FORMAT=", "--management.tracing.export.enabled=false"));
        for (var name : List.of("REDIS_HOST", "leaderboard.redis.port", "LEADERBOARD_REDIS_PASSWORD", "spring.kafka.bootstrap-servers", "spring.datasource.url",
                "LEADERBOARD_DB_PASSWORD", "GATEWAY_TO_LEADERBOARD_TOKEN", "leaderboard.topics.activities", "spring.kafka.consumer.group-id")) {
            arguments.add("--" + name + "=" + environment.getProperty(name));
        }
        var last = new HashMap<String, Activity>();
        try (var second = new SpringApplicationBuilder(LeaderboardApplication.class).run(arguments.toArray(String[]::new))) {
            var other = new Api(Integer.parseInt(second.getEnvironment().getProperty("local.server.port")));
            // Events go on while the partitions change hands, Redis forgets, and at the end the second instance leaves.
            for (int round = 0; round < 3; round++) {
                for (int i = 0; i < 20; i++) {
                    var name = "both-" + i;
                    var now = last.get(name);
                    last.put(name, send(now == null ? activity(name, "GB", "RUN", i % 3, 100 + i)
                            : now.as(now.type().equals("RUN") ? "RIDE" : "RUN")));
                    if (i == 10) {
                        REDIS.commands().flushall();
                    }
                }
                awaitApplied();
                awaitBuilt();
                boardsAreTrue(REGIONS);
                var expected = truth("RUN", "GB", "all-time");
                for (var answer : Together.run(6, i -> (i % 2 == 0 ? api : other).get("nobody", "/api/leaderboards/RUN?region=GB&limit=100"))) {
                    assertThat(places(answer)).isEqualTo(expected);
                }
            }
            last.replaceAll((_, activity) -> send(activity.deleted()));
        }
        awaitApplied();
        boardsAreTrue(REGIONS);
        assertThat(metres("RUN", "GB", "both-1") + metres("RIDE", "GB", "both-1")).isZero();
    }

    private Map<String, List<Place>> truths() {
        var truths = new HashMap<String, List<Place>>();
        for (var type : new String[] {"RUN", "RIDE"}) {
            for (var region : REGIONS) {
                truths.put(type + " " + region + " all-time", truth(type, region, "all-time"));
            }
        }
        return truths;
    }
}
