package com.engineeringwithspringboot.strava.systemtests.ep02;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.strava.phone.Course;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;

/** Only what lies between a start and the next pause counts. */
class SegmentStatsTest extends PauseContract {

    @Override
    String stats() {
        return "segments";
    }

    /**
     * A real clock doesn't start on the second. Points are stored to the millisecond; if the state log were finer, the
     * first point after each start would seem to come before it, and its stretch would be missing.
     */
    @Test
    void theFirstStretchAfterEachStartCounts() {
        api.athlete("bea", "ZA");
        var started = start().plusNanos(508_136_461);
        var first = Course.ride(3).points(6, Duration.ofSeconds(2), started);
        var resumed = first.getLast().at().plus(Duration.ofMinutes(1));
        var second = Course.ride(4).points(6, Duration.ofSeconds(2), resumed);
        var phone = phone("bea");
        phone.start("RIDE", false, started);
        first.forEach(phone::gps);
        phone.pause(first.getLast().at());
        phone.resume(resumed);
        second.forEach(phone::gps);
        phone.stop(second.getLast().at());
        assertThat(phone.sync()).isTrue();

        assertThat(api.feed("bea", "USER", null, 1).activities().getFirst().distanceMeters())
                .isCloseTo(metres(first) + metres(second), org.assertj.core.data.Offset.offset(1));
    }

    /** The source's API: "pause" is still being saved when "complete" comes in, so both have read the same log. */
    @Test
    void aPauseBeingSavedIsNotLostToTheEnd() throws Exception {
        api.athlete("cal", "ZA");
        var started = api.call(HttpMethod.POST, "cal", "/v1/athletes/cal/activities",
                Map.of("type", "RUN", "at", start())).ok();
        var activity = "/v1/athletes/cal/activities/" + started.get("activityId").asString();
        var calls = new ArrayList<CompletableFuture<Integer>>();
        for (int i = 0; i < system.shards(); i++) {
            try (var connection = system.shard(i); var statement = connection.createStatement()) {
                connection.setAutoCommit(false);
                try (var rs = statement.executeQuery("SELECT 1 FROM activities WHERE athlete_id = 'cal' FOR UPDATE")) {
                    if (!rs.next()) {
                        continue;
                    }
                }
                calls.add(change(activity, "PAUSED", start().plusSeconds(300)));
                awaitWaiting(i, 1);
                calls.add(change(activity, "COMPLETE", start().plusSeconds(600)));
                awaitWaiting(i, 2);
                connection.commit();
                for (var call : calls) {
                    assertThat(call.get(5, TimeUnit.SECONDS)).isEqualTo(200);
                }
            }
        }
        assertThat(api.call(HttpMethod.GET, "cal", activity, null).ok().get("movingSeconds").asInt())
                .as("seconds in motion: up to the pause").isEqualTo(300);
    }

    private CompletableFuture<Integer> change(String activity, String state, Instant at) {
        return CompletableFuture.supplyAsync(() ->
                api.call(HttpMethod.PATCH, "cal", activity, Map.of("state", state, "at", at)).status());
    }

    private void awaitWaiting(int shard, int transactions) {
        await().atMost(Duration.ofSeconds(2)).until(() -> {
            try (var connection = system.shard(shard); var statement = connection.createStatement();
                 var rs = statement.executeQuery("""
                         SELECT count(*) FROM pg_stat_activity
                         WHERE datname = current_database() AND wait_event_type = 'Lock'""")) {
                rs.next();
                return rs.getInt(1) == transactions;
            }
        });
    }
}
