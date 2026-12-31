package com.engineeringwithspringboot.showcase.uber.location.drivers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.uber.location.regions.Place;
import com.engineeringwithspringboot.showcase.uber.location.regions.Regions;
import com.engineeringwithspringboot.showcase.uber.location.regions.Shards;
import com.engineeringwithspringboot.showcase.uber.location.support.Api;
import com.engineeringwithspringboot.showcase.uber.location.support.Ground;
import com.engineeringwithspringboot.showcase.uber.location.support.LocationTest;
import com.engineeringwithspringboot.showcase.uber.location.support.Redis;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.apache.kafka.common.utils.Utils;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** "I can't say" is 503, and never "nobody is there"; what the other servers know stays there. */
@ExtendWith(OutputCaptureExtension.class)
@DirtiesContext
class OutageTest extends LocationTest {

    private static final List<Redis> REDIS = Redis.threeNotStarted();

    @DynamicPropertySource
    static void own(DynamicPropertyRegistry registry) {
        REDIS.parallelStream().forEach(Redis::start);
        registry.add("location.redis.nodes", () -> Redis.nodes(REDIS));
        ownTopic(registry);
    }

    @AfterAll
    static void stop() {
        REDIS.forEach(Redis::stop);
    }

    @Autowired
    Regions regions;

    @Override
    protected List<Redis> redis() {
        return REDIS;
    }

    @Test
    void oneServerIsAway(CapturedOutput output) {
        awaitReady();
        var lost = placeOn(1);
        var kept = placeOn(0);
        var dee = driverOn(0);
        var eli = driverOn(0);
        var finn = driverOn(1);
        onDuty(dee, kept);
        var session = onDuty(eli, lost);
        REDIS.get(1).kill();
        try {
            await().atMost(Duration.ofSeconds(5)).until(() -> !ready());
            unavailable(search(lost, 1_000, 10));
            unavailable(api.get("gwen", "/api/dispatch/drivers?radiusMetres=1000&lat=" + lost.lat() + "&lng=" + lost.lng()));
            unavailable(ping(eli, session, 2, lost));
            unavailable(ping(finn, session(), 1, kept));
            unavailable(position(finn));
            assertThat(near(kept, 1_000, 10)).as("the rest goes on").containsExactly(dee);
            assertThat(position(eli).status()).isEqualTo(200);
            assertThat(alive()).isTrue();
        } finally {
            REDIS.get(1).start();
        }
        awaitReady();
        assertThat(near(lost, 1_000, 10)).as("empty now").isEmpty();
        assertThat(ping(eli, session, 3, lost).status()).isEqualTo(204);
        assertThat(near(lost, 1_000, 10)).containsExactly(eli);
        assertThat(output.getAll().split("Redis 2 isn't answering", -1)).hasSize(2);
        assertThat(output.getAll().split("Redis 2 is back", -1)).hasSize(2);
    }

    /** It stands still in the middle of going off duty: the phone says it again, and then it has to be true. */
    @Test
    void offDutyInTwoTries() {
        awaitReady();
        var here = placeOn(2);
        var dee = driverOn(0);
        var session = onDuty(dee, here);
        REDIS.get(2).pause();
        try {
            unavailable(offDuty(dee, session));
        } finally {
            REDIS.get(2).goOn();
        }
        awaitReady();
        // What was sent to a server that stood still is carried out when it goes on. Put them back as if it had been lost.
        await().atMost(Duration.ofSeconds(5)).until(() -> near(here, 1_000, 10).isEmpty());
        var region = "geo:region:" + regions.of(here);
        REDIS.get(2).commands().geoadd(region + ":positions", here.lng(), here.lat(), dee);
        REDIS.get(2).commands().zadd(region + ":seen", clock.millis(), dee);
        assertThat(offDuty(dee, session).status()).isEqualTo(204);
        assertThat(near(here, 1_000, 10)).as("nobody finds them after a 204").isEmpty();
    }

    /** ride-service's event waits until its server is back; those of drivers on other servers don't. */
    @Test
    void anEventWaitsForItsServer() {
        awaitReady();
        var here = placeOn(0);
        var there = placeOn(0);
        var dee = driverOn(2);
        var eli = Stream.generate(() -> driverOn(0)).filter(d -> partition(d) != partition(dee)).findFirst().orElseThrow();
        onDuty(dee, here);
        onDuty(eli, there);
        REDIS.get(2).pause();
        try {
            onRide(dee, true, 1);
            onRide(eli, true, 1);
            await().atMost(Duration.ofSeconds(15)).until(() -> near(there, 1_000, 10).isEmpty());
            assertThat(near(here, 1_000, 10)).containsExactly(dee);
        } finally {
            REDIS.get(2).goOn();
        }
        awaitApplied();
        assertThat(near(here, 1_000, 10)).isEmpty();
        assertThat(near(there, 1_000, 10)).isEmpty();
    }

    /** J6: all three are killed and come back empty. The next ping of each driver puts them on the map again. */
    @Test
    void redisForgetsEverybody() {
        awaitReady();
        var here = placeOn(0);
        var dee = somebody("dee");
        var finn = somebody("finn");
        var session = onDuty(dee, here);
        var other = onDuty(finn, here);
        onRide(finn, true, 1);
        awaitApplied();
        REDIS.parallelStream().forEach(Redis::kill);
        unavailable(search(here, 1_000, 10));
        unavailable(position(finn));
        REDIS.parallelStream().forEach(Redis::start);
        await().atMost(Duration.ofSeconds(3)).pollInterval(Duration.ofMillis(100)).until(() -> ping(dee, session, 2, here).status() == 204);
        assertThat(near(here, 1_000, 10)).containsExactly(dee);
        ping(finn, other, 2, here);
        assertThat(near(here, 1_000, 10)).as("nobody knows of their ride until the next event").containsExactlyInAnyOrder(dee, finn);
        onRide(finn, true, 1);
        awaitApplied();
        assertThat(near(here, 1_000, 10)).containsExactly(dee);
    }

    private static int partition(String key) {
        return Utils.toPositive(Utils.murmur2(key.getBytes(StandardCharsets.UTF_8))) % 4;
    }

    private void unavailable(Api.Reply reply) {
        isProblem(reply, 503, "positions-unavailable");
        assertThat(reply.text("detail")).isEqualTo("We can't say where drivers are right now.");
    }

    private void awaitReady() {
        await().atMost(Duration.ofSeconds(15)).pollInterval(Duration.ofMillis(50)).until(this::ready);
    }

    private static String driverOn(int shard) {
        return Stream.generate(() -> somebody("d")).filter(d -> Shards.of(d, 3) == shard).findFirst().orElseThrow();
    }

    /** All regions within a kilometre of it are on this server. */
    private Place placeOn(int shard) {
        return Stream.generate(LocationTest::somewhere).flatMap(p -> IntStream.range(0, 8).mapToObj(i -> Ground.from(p, 0, 12_000 * i)))
                .filter(p -> regions.touching(p, 1_000).stream().allMatch(r -> Shards.of(r, 3) == shard)).findFirst().orElseThrow();
    }
}
