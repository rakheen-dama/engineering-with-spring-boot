package com.engineeringwithspringboot.strava.systemtests.ep01;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.engineeringwithspringboot.strava.activity.domain.ActivityIds;
import com.engineeringwithspringboot.strava.phone.Course;
import com.engineeringwithspringboot.strava.systemtests.support.Api;
import com.engineeringwithspringboot.strava.systemtests.support.Infra;
import com.engineeringwithspringboot.strava.systemtests.support.Service;
import com.engineeringwithspringboot.strava.systemtests.support.SystemTest;
import io.lettuce.core.RedisClient;
import io.lettuce.core.RedisURI;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.DriverManager;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.http.HttpMethod;

/** The system as it runs by default: every episode's fix together, one run through all of it, and its borders. */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class WholeSystemTest extends SystemTest {

    @Test
    @Order(1)
    void aSharedRunIsFollowedSavedAndCounted() {
        api.athlete("ada", "ZA");
        api.athlete("ben", "KE");
        api.friends("ada", "ben");
        var first = Course.run(1).points(61, EVERY_5_SECONDS, start());
        var resumed = first.getLast().at().plus(Duration.ofMinutes(5));
        var second = Course.run(2).points(61, EVERY_5_SECONDS, resumed);

        var phone = phone("ada");
        phone.start("RUN", true, start());
        first.forEach(phone::gps);
        eventually("Ben follows", () -> api.live("ben", "ada", null).points().size(), 61);
        phone.pause(first.getLast().at());
        assertThat(api.live("ben", "ada", null).state()).isEqualTo("PAUSED");
        phone.resume(resumed);
        second.forEach(phone::gps);
        phone.stop(second.getLast().at());
        assertThat(phone.sync()).isTrue();

        assertThat(api.live("ben", "ada", null).state()).isEqualTo("FINISHED");
        var saved = api.feed("ben", "FRIENDS", null, 20).activities().getFirst();
        assertThat(api.detail("ben", "ada", saved.activityId()).movingSeconds()).isEqualTo(600);
        eventually("the leaderboard", () -> api.top("RUN", "ZA", "week", 10),
                List.of(new Api.Entry("ada", saved.distanceMeters())));
    }

    private int sentInChunks(String path) {
        var request = HttpRequest.newBuilder(URI.create(system.uri(Service.GATEWAY) + path)).header("X-Athlete-Id", "ada")
                .header("Content-Type", "application/json").timeout(Duration.ofSeconds(10))
                .PUT(HttpRequest.BodyPublishers.ofInputStream(() -> new ByteArrayInputStream(new byte[2_000_000]))).build();
        try (var http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build()) {
            return http.send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
        } catch (IOException | InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    @Order(2)
    void noServiceReadsAnothersDatabase() {
        assertThatThrownBy(() -> DriverManager.getConnection(Infra.jdbcUrl(system.shardDatabase(0)), "leaderboard",
                "leaderboard")).hasMessageContaining("permission denied");
        assertThatThrownBy(() -> DriverManager.getConnection(Infra.jdbcUrl(system.leaderboardDatabaseName()),
                "activity", "activity")).hasMessageContaining("permission denied");
    }

    @Test
    @Order(3)
    void noServiceTouchesAnothersKeys() {
        var client = RedisClient.create(RedisURI.builder(RedisURI.create(Infra.redisUri()))
                .withAuthentication("live", "live".toCharArray()).build());
        try (var connection = client.connect()) {
            assertThatThrownBy(() -> connection.sync().zadd("board:total:RUN:world", 1, "me"))
                    .hasMessageContaining("NOPERM");
            assertThatThrownBy(() -> connection.sync().flushall()).hasMessageContaining("NOPERM");
        } finally {
            client.shutdown();
        }
    }

    @Test
    @Order(4)
    void nobodyWritesForSomebodyElse() {
        var mine = "/v1/athletes/ada/activities/" + api.feed("ada", "USER", null, 1).activities().getFirst().activityId();
        var point = Course.run(9).points(1, EVERY_5_SECONDS, start());
        assertThat(api.call(HttpMethod.POST, "eve", "/v1/athletes/ada/live", Map.of("activityId", "x", "type", "RUN",
                "state", "RECORDING", "distanceMeters", 0, "movingSeconds", 0, "points", List.of())).status())
                .isEqualTo(403);
        assertThat(api.call(HttpMethod.DELETE, "eve", mine, null).status()).isEqualTo(403);
        assertThat(api.call(HttpMethod.PATCH, "eve", mine, Map.of("type", "RIDE")).status()).isEqualTo(403);
        assertThat(api.call(HttpMethod.PUT, "eve", mine + "/points/0", point).status()).isEqualTo(403);
        assertThat(api.call(HttpMethod.PUT, "eve", "/v1/athletes/ada", Map.of("country", "KE")).status()).isEqualTo(403);
        assertThat(api.call(HttpMethod.PUT, "eve", "/v1/friendships/ada/ben", null).status()).isEqualTo(403);
        assertThat(api.call(HttpMethod.GET, "ada", mine, null).status()).as("still there").isEqualTo(200);
    }

    @Test
    @Order(5)
    void theGatewayKeepsInternalsInsideAndSaysWhoIsDown() {
        assertThat(api.call(HttpMethod.POST, "ada", "/internal/activities", List.of()).status()).isEqualTo(404);
        assertThat(api.call(HttpMethod.GET, "ada", "/internal/live/ada/x/points", null).status()).isEqualTo(404);
        assertThat(api.call(HttpMethod.GET, "ada", "/v1/leaderboards/SWIM", null).status()).isEqualTo(400);
        var route = Course.run(3).points(5_000, EVERY_5_SECONDS, start());
        var activity = "/v1/athletes/ada/activities/" + ActivityIds.at(start());
        assertThat(api.call(HttpMethod.PUT, "ada", activity + "/points/0", route).status())
                .as("the most points a request may hold").isEqualTo(204);
        assertThat(api.call(HttpMethod.PUT, "ada", activity + "/points/0", "x".repeat(1_100_000)).status())
                .as("more than the gateway takes into memory").isEqualTo(413);
        assertThat(sentInChunks(activity + "/points/0")).as("a body that doesn't say how long it is").isEqualTo(411);
        assertThat(api.call(HttpMethod.POST, "ada", "/v1/leaderboards/RUN", "x").status()).isEqualTo(404);
        system.stop(Service.LIVE);
        assertThat(api.call(HttpMethod.GET, "ada", "/v1/athletes/ada/live", null).status()).isEqualTo(502);
        assertThat(api.feed("ben", "FRIENDS", null, 20).activities()).as("the feed doesn't need it").hasSize(1);
    }
}
