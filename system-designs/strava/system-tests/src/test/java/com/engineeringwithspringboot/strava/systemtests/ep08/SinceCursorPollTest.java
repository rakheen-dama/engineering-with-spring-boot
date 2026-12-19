package com.engineeringwithspringboot.strava.systemtests.ep08;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.strava.activity.domain.ActivityIds;
import com.engineeringwithspringboot.strava.phone.Course;
import com.engineeringwithspringboot.strava.phone.recording.GpsPoint;
import com.engineeringwithspringboot.strava.systemtests.support.Redis;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;

/** A poll says what it has seen, and gets what arrived after that. */
class SinceCursorPollTest extends LivePollContract {

    @Override
    String poll() {
        return "since-cursor";
    }

    /** The cursor counts arrivals, not positions: a point that was overtaken on the way is still "after" it. */
    @Test
    void anOvertakenPointStillReachesTheFriend() {
        var run = Course.run(2).points(3, EVERY_5_SECONDS, start());
        var id = ActivityIds.at(start());
        send("cal", id, 0, run.get(0), "RECORDING");
        send("cal", id, 2, run.get(2), "RECORDING");
        var first = api.live("cal", "cal", null);
        assertThat(first.points()).containsExactly(run.get(0), run.get(2));

        send("cal", id, 1, run.get(1), "RECORDING");
        send("cal", id, 2, run.get(2), "RECORDING");                  // and one that was sent twice
        assertThat(api.live("cal", "cal", first).points()).containsExactly(run.get(1));
    }

    /** The next run starts a new session; a straggler of the last one doesn't bring that back. */
    @Test
    void aNewRunReplacesTheLast() {
        var yesterday = Course.run(3).points(2, EVERY_5_SECONDS, start().minus(Duration.ofDays(1)));
        var today = Course.run(4).points(2, EVERY_5_SECONDS, start());
        var old = ActivityIds.at(yesterday.getFirst().at());
        var current = ActivityIds.at(today.getFirst().at());
        send("dee", old, 0, yesterday.get(0), "FINISHED");
        var last = api.live("dee", "dee", null);
        assertThat(last.state()).isEqualTo("FINISHED");

        send("dee", current, 0, today.get(0), "RECORDING");
        send("dee", old, 1, yesterday.get(1), "RECORDING");
        var now = api.live("dee", "dee", last);
        assertThat(now.activityId()).isEqualTo(current.toString());
        assertThat(now.points()).as("from the beginning of the new run").containsExactly(today.get(0));
    }

    /** Redis has no persistence here. Who may follow whom is read again from the topic. */
    @Test
    void friendsCanFollowAgainAfterRedisLostItsMemory() {
        api.athlete("fay", "ZA");
        api.athlete("gus", "ZA");
        api.friends("fay", "gus");
        var run = Course.run(5).points(2, EVERY_5_SECONDS, start());
        var id = ActivityIds.at(start());
        send("fay", id, 0, run.get(0), "RECORDING");
        eventually("Gus follows", () -> api.live("gus", "fay", null) != null, true);

        api.athlete("hal", "ZA");
        api.friends("fay", "hal");
        eventually("Hal follows", () -> api.live("hal", "fay", null) != null, true);
        api.call(HttpMethod.DELETE, "fay", "/v1/friendships/fay/hal", null).ok();
        eventually("Hal no longer does", () -> api.live("hal", "fay", null) == null, true);

        assertThat(Redis.forget(system.livePrefix())).as("keys Redis lost").isPositive();
        send("fay", id, 1, run.get(1), "RECORDING");
        var deadline = System.nanoTime() + Duration.ofSeconds(8).toNanos();
        do {                                                  // the topic still has the event that made Hal a friend
            assertThat(api.live("hal", "fay", null)).as("Hal, while the copy is made again").isNull();
            assertThat(System.nanoTime()).as("Gus follows again in time").isLessThan(deadline);
        } while (api.live("gus", "fay", null) == null);
        assertThat(api.live("hal", "fay", null)).as("Hal, after it").isNull();
    }

    private void send(String athlete, UUID activity, int seq, GpsPoint p, String state) {
        api.call(HttpMethod.POST, athlete, "/v1/athletes/" + athlete + "/live", Map.of("activityId", activity,
                "type", "RUN", "state", state, "distanceMeters", seq, "movingSeconds", seq, "points",
                List.of(Map.of("seq", seq, "lat", p.lat(), "lon", p.lon(), "at", p.at())))).ok();
    }
}
