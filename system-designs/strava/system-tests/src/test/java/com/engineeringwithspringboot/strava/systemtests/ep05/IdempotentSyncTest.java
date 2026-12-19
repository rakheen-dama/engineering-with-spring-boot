package com.engineeringwithspringboot.strava.systemtests.ep05;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.strava.activity.domain.ActivityIds;
import com.engineeringwithspringboot.strava.phone.Course;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;

/** The phone names the activity and every position in it, so sending anything again means the same thing. */
class IdempotentSyncTest extends LostReplyContract {

    @Override
    String sync() {
        return "idempotent";
    }

    /** "Complete, 361 points" when only some are there: not saved as a shorter run, but told what is missing. */
    @Test
    void anIncompleteActivityIsNotSaved() {
        api.athlete("bea", "ZA");
        var run = Course.run(2).points(361, EVERY_5_SECONDS, start());
        var id = ActivityIds.at(start());
        var activity = "/v1/athletes/bea/activities/" + id;
        var complete = Map.of("type", "RUN", "points", 361, "states", List.of(
                Map.of("state", "STARTED", "at", start()), Map.of("state", "COMPLETE", "at", run.getLast().at())));
        api.call(HttpMethod.PUT, "bea", activity + "/points/0", run.subList(0, 100)).ok();
        api.call(HttpMethod.PUT, "bea", activity + "/points/200", run.subList(200, 361)).ok();

        var refused = api.call(HttpMethod.PUT, "bea", activity, complete);
        assertThat(refused.status()).isEqualTo(409);
        assertThat(refused.body().get("missingFrom").asInt()).isEqualTo(100);
        assertThat(api.feed("bea", "USER", null, 1).activities()).isEmpty();

        api.call(HttpMethod.PUT, "bea", activity + "/points/90", run.subList(90, 210)).ok();   // overlaps both sides
        api.call(HttpMethod.PUT, "bea", activity, complete).ok();
        assertThat(api.detail("bea", "bea", id).route()).isEqualTo(run);
    }

    /** A phone that never heard that its run was saved sends it again after the athlete deleted it on the web. */
    @Test
    void aDeletedActivityStaysDeleted() {
        api.athlete("cal", "ZA");
        var run = Course.run(3).points(13, EVERY_5_SECONDS, start());
        var id = api.save("cal", "RUN", run, run.getLast().at());
        api.delete("cal", id);

        var activity = "/v1/athletes/cal/activities/" + id;
        api.call(HttpMethod.PUT, "cal", activity + "/points/0", run).ok();
        api.call(HttpMethod.PUT, "cal", activity, Map.of("type", "RUN", "points", 13, "states", List.of(
                Map.of("state", "STARTED", "at", start()),
                Map.of("state", "COMPLETE", "at", run.getLast().at())))).ok();
        assertThat(api.feed("cal", "USER", null, 1).activities()).isEmpty();
        assertThat(api.open("cal", "cal", id).status()).isEqualTo(404);
    }
}
