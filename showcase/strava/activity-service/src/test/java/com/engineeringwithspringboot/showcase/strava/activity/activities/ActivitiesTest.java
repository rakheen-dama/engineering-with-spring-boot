package com.engineeringwithspringboot.showcase.strava.activity.activities;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.strava.activity.support.ActivityTest;
import com.engineeringwithspringboot.showcase.strava.activity.support.Api;
import com.engineeringwithspringboot.showcase.strava.activity.support.Contract;
import com.engineeringwithspringboot.showcase.strava.activity.support.Recording;
import org.junit.jupiter.api.Test;

/** A saved activity: who sees it, and what its athlete can do to it. */
class ActivitiesTest extends ActivityTest {

    private static final String ACTIVITY = "/api/athletes/{athleteId}/activities/{activityId}";

    @Test
    void seenByItsAthleteAndFriendsOnly() {
        var ada = athlete();
        var ben = athlete(ada, false);
        var cleo = athlete();
        var run = Recording.run(1, 200, hoursAgo(3));
        api.save(ada, run);

        var own = api.activity(ada, ada, run.id()).ok();
        Contract.fits("get", ACTIVITY, own);
        assertThat(own.body().at("/outline/lat")).hasSize(64);
        assertThat(own.body().at("/athlete/athleteId").asString()).isEqualTo(ada);
        assertThat(own.text("startedAt")).isEqualTo(run.start().toString());
        assertThat(own.text("endedAt")).isEqualTo(run.end().toString());
        Contract.fits("get", ACTIVITY + "/route", api.route(ada, ada, run.id()).ok());
        assertThat(api.route(ada, ada, run.id()).fact("route-from-postgres")).matches("route: ([0-9]+ bytes|[0-9.]+ KB) in Postgres");

        api.put(ben, "/api/friends/" + ada, null).ok();                                 // asking shows nothing yet
        for (var other : new String[] {ben, cleo}) {
            api.activity(other, ada, run.id()).isProblem(404, "not-found");
            api.route(other, ada, run.id()).isProblem(404, "not-found");
        }
        api.put(ada, "/api/friends/" + ben, null).ok();
        assertThat(api.activity(ben, ada, run.id()).ok().number("distanceMeters")).isEqualTo(own.number("distanceMeters"));
        assertThat(run.is(api.route(ben, ada, run.id()).ok().body().get("points"))).isTrue();
        api.activity(cleo, ada, run.id()).isProblem(404, "not-found");

        api.delete(ada, "/api/friends/" + ben).ok();
        api.activity(ben, ada, run.id()).isProblem(404, "not-found");
        api.activity(ben, "nobody-at-all", run.id()).isProblem(404, "not-found");
        api.get(ada, "/api/athletes/" + ada + "/activities/nonsense").isProblem(404, "not-found");
    }

    @Test
    void correctingTellsTheOthersOnce() {
        var ada = athlete();
        var run = Recording.run(2, 50, hoursAgo(3));
        api.save(ada, run);
        var path = Api.path(ada, run.id());
        var corrected = api.patch(ada, path, "{\"type\":\"RIDE\"}").ok();
        Contract.fits("patch", ACTIVITY, corrected);
        assertThat(corrected.text("type")).isEqualTo("RIDE");
        assertThat(corrected.number("version")).isEqualTo(2);
        assertThat(api.patch(ada, path, "{\"type\":\"RIDE\"}").ok().number("version")).as("the same again").isEqualTo(2);
        api.patch(ada, path, "{}").isInvalid("type");
        api.patch(ada, Api.path(ada, Recording.id(hoursAgo(1))), "{\"type\":\"RIDE\"}").isProblem(404, "not-found");
        assertOpens(ada, run);
    }

    /** Gone for everybody, and where somebody lives with it. */
    @Test
    void deletedForGood() {
        var ada = athlete();
        var run = Recording.run(3, 50, hoursAgo(3));
        api.save(ada, run);
        var path = Api.path(ada, run.id());
        api.delete(ada, path).ok();
        api.delete(ada, path).ok();
        api.activity(ada, ada, run.id()).isProblem(404, "not-found");
        api.route(ada, ada, run.id()).isProblem(404, "not-found");
        api.patch(ada, path, "{\"type\":\"RIDE\"}").isProblem(404, "not-found");
        assertThat(count(ada, "SELECT count(*) FROM routes WHERE athlete_id = ?", ada)).isZero();
        assertThat(count(ada, "SELECT jsonb_array_length(outline -> 'lat') FROM activities WHERE athlete_id = ?", ada)).isZero();
        assertThat(count(ada, "SELECT version FROM activities WHERE athlete_id = ?", ada)).as("deleted once").isEqualTo(2);

        var never = Recording.run(4, 5, hoursAgo(2));
        api.points(ada, never, 0, 5).ok();
        api.delete(ada, Api.path(ada, never.id())).isProblem(404, "not-found");
    }
}
