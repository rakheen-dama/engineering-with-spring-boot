package com.engineeringwithspringboot.strava.systemtests.ep01;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.strava.activity.archive.ArchiveJob;
import com.engineeringwithspringboot.strava.activity.domain.ActivityIds;
import com.engineeringwithspringboot.strava.phone.Course;
import com.engineeringwithspringboot.strava.phone.recording.GpsPoint;
import com.engineeringwithspringboot.strava.systemtests.support.Api;
import com.engineeringwithspringboot.strava.systemtests.support.Events;
import com.engineeringwithspringboot.strava.systemtests.support.Infra;
import com.engineeringwithspringboot.strava.systemtests.support.Service;
import com.engineeringwithspringboot.strava.systemtests.support.SystemTest;
import com.engineeringwithspringboot.strava.systemtests.support.SystemUnderTest;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;

/**
 * What Eve can do to Ada with nothing but requests in her own name. Activity ids are made on the phone, and whoever
 * follows a run sees its id, so an id alone must never decide whose data is meant. One shard, so that nobody is kept
 * apart by luck.
 */
class OthersDataTest extends SystemTest {

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.shards(1).set(Service.ACTIVITY, "activity.storage.endpoint", Infra.storage());
    }

    @Test
    void anotherAthletesActivityIdLeadsNowhere() {
        api.athlete("ada", "ZA");
        api.athlete("eve", "KE");
        var at = Instant.parse("2026-06-10T07:00:00Z");                     // old enough to be archived
        var adas = Course.run(1).points(61, EVERY_5_SECONDS, at);
        var eves = Course.run(2).points(61, EVERY_5_SECONDS, at.plus(Duration.ofHours(1)));
        var id = ActivityIds.at(at);

        putPoints("eve", id, eves);                                         // before Ada's phone has synced
        complete("eve", id, eves);
        putPoints("ada", id, adas);
        complete("ada", id, adas);
        assertThat(api.detail("ada", "ada", id).route()).as("Ada's route").isEqualTo(adas);

        api.changeType("eve", id, "RIDE");                                  // a newer version of "the same" activity
        new Events(system).awaitApplied();
        assertThat(api.top("RUN", "world", "all-time", 10)).contains(new Api.Entry("ada", metres(adas)))
                .noneMatch(e -> e.athleteId().equals("eve"));
        assertThat(api.top("RIDE", "world", "all-time", 10)).contains(new Api.Entry("eve", metres(eves)))
                .noneMatch(e -> e.athleteId().equals("ada"));

        system.bean(Service.ACTIVITY, ArchiveJob.class).run();
        assertThat(api.detail("ada", "ada", id).route()).as("Ada's archived route").isEqualTo(adas);
        assertThat(api.detail("eve", "eve", id).route()).as("Eve's archived route").isEqualTo(eves);
    }

    @Test
    void askingToBeFriendsShowsNothingYet() {
        api.athlete("bea", "ZA");
        api.athlete("sam", "KE");
        var run = Course.run(3).points(13, EVERY_5_SECONDS, start());
        var id = api.save("bea", "RUN", run, run.getLast().at());
        var phone = phone("bea");
        phone.start("RUN", true, start().plus(Duration.ofHours(1)));

        assertThat(api.call(HttpMethod.PUT, "sam", "/v1/friendships/sam/bea", null).status()).isEqualTo(204);
        new Events(system).awaitApplied();
        assertThat(api.open("sam", "bea", id).status()).as("her run").isEqualTo(404);
        assertThat(api.feed("sam", "FRIENDS", null, 10).activities()).as("his feed").isEmpty();
        assertThat(api.live("sam", "bea", null)).as("where she is").isNull();
        assertThat(api.call(HttpMethod.PUT, "sam", "/v1/friendships/bea/sam", null).status())
                .as("saying yes for her").isEqualTo(403);

        assertThat(api.call(HttpMethod.PUT, "bea", "/v1/friendships/bea/sam", null).status()).isEqualTo(204);
        assertThat(api.open("sam", "bea", id).status()).as("her run, once she agreed").isEqualTo(200);
        assertThat(api.feed("sam", "FRIENDS", null, 10).activities()).hasSize(1);
        eventually("he follows her", () -> api.live("sam", "bea", null) != null, true);
    }

    private void putPoints(String athlete, UUID id, List<GpsPoint> route) {
        api.call(HttpMethod.PUT, athlete, "/v1/athletes/" + athlete + "/activities/" + id + "/points/0", route).ok();
    }

    private void complete(String athlete, UUID id, List<GpsPoint> route) {
        api.call(HttpMethod.PUT, athlete, "/v1/athletes/" + athlete + "/activities/" + id, Map.of("type", "RUN",
                "points", route.size(), "states", List.of(Map.of("state", "STARTED", "at", route.getFirst().at()),
                        Map.of("state", "COMPLETE", "at", route.getLast().at())))).ok();
    }
}
