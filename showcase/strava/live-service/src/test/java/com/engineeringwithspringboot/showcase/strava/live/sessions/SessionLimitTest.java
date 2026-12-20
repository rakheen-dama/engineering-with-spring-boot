package com.engineeringwithspringboot.showcase.strava.live.sessions;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.strava.live.support.LiveTest;
import com.engineeringwithspringboot.showcase.strava.live.support.Redis;
import com.engineeringwithspringboot.showcase.strava.live.support.Together;
import java.time.Instant;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** One athlete can't fill the Redis that everybody's sessions and boards are in, nor get it killed by asking. */
@DirtiesContext
class SessionLimitTest extends LiveTest {

    private static final int LONGEST = 50_000;
    private static final Redis REDIS = Redis.notStarted();

    @DynamicPropertySource
    static void own(DynamicPropertyRegistry registry) {
        REDIS.start();
        registry.add("live.redis.port", REDIS::port);
        ownTopic(registry);
    }

    @AfterAll
    static void stop() {
        REDIS.stop();
    }

    @Override
    protected Redis redis() {
        return REDIS;
    }

    @Test
    void aSessionHoldsNoMoreThanTheLongestRecording() {
        awaitCopied();
        var ada = somebody("ada");
        var ride = newActivity();
        Together.run(4, sender -> {
            for (int from = sender * 100; from < LONGEST; from += 400) {
                assertThat(share(ada, update(ride, "RECORDING", from, from, from + 100)).status()).isEqualTo(204);
            }
            return null;
        });
        assertThat(points(ada)).isEqualTo(LONGEST);
        var before = poll(ada, ada, null);

        // The same places in the recording, elsewhere: other points. The rest of the update counts.
        for (int i = 0; i < 5; i++) {
            assertThat(share(ada, update(ride, "PAUSED", 60_000, 0, 100).replace("10.5", "11." + (5 + i))).status()).isEqualTo(204);
        }
        assertThat(points(ada)).as("points kept").isEqualTo(LONGEST);
        var after = poll(ada, ada, before.body());
        assertThat(seqs(after)).isEmpty();
        assertThat(after.text("state")).isEqualTo("PAUSED");
        assertThat(after.body().required("distanceMeters").asInt()).isEqualTo(60_000);
        assertThat(after.body().required("movingSeconds").asInt()).isEqualTo(7_500);
        assertThat(Instant.parse(after.text("heardAt"))).isAfter(Instant.parse(before.text("heardAt")));

        // As many first polls of it as the service takes at once, 2 MB each. Compose's Redis has 128 MB, and everybody else goes on.
        var ben = somebody("ben");
        var server = server();
        for (int round = 0; round < 3; round++) {
            var answers = Together.run(100, i -> i % 10 == 0 ? share(ben, update(newActivity(), "RECORDING", 0, 0, 1)) : poll(ada, ada, null));
            for (int i = 0; i < answers.size(); i++) {
                assertThat(answers.get(i).code()).as("answer %d", i).isIn(i % 10 == 0 ? new Object[] {null} : new Object[] {null, "busy"});
            }
        }
        assertThat(server()).as("Redis wasn't killed and started again").isEqualTo(server);
        assertThat(points(ada)).isEqualTo(LONGEST);
        assertThat(seqs(poll(ada, ada, null))).hasSize(LONGEST);
    }

    private static long points(String athlete) {
        return REDIS.commands().zcard("live:points:" + athlete);
    }

    private static String server() {
        return REDIS.commands().info("server").lines().filter(line -> line.startsWith("run_id:")).findFirst().orElseThrow();
    }
}
