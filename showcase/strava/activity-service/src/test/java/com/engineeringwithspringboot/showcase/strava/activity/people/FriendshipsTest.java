package com.engineeringwithspringboot.showcase.strava.activity.people;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.strava.activity.support.ActivityTest;
import com.engineeringwithspringboot.showcase.strava.activity.support.Api;
import com.engineeringwithspringboot.showcase.strava.activity.support.Contract;
import com.engineeringwithspringboot.showcase.strava.activity.support.Together;
import java.util.List;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;

/** contracts/README.md, "Friends". */
class FriendshipsTest extends ActivityTest {

    private String seen(String viewer, String other) {
        var answer = api.get(viewer, "/api/friends").ok();
        Contract.fits("get", "/api/friends", answer);
        return answer.body().get("items").valueStream().filter(f -> f.at("/athlete/athleteId").asString().equals(other))
                .map(f -> f.get("status").asString()).findFirst().orElse("not there");
    }

    private Api.Reply yes(String me, String friend) {
        return api.put(me, "/api/friends/" + friend, null).ok();
    }

    private void no(String me, String friend) {
        assertThat(api.delete(me, "/api/friends/" + friend).status()).isEqualTo(204);
    }

    private long version(String athlete, String friend) {
        return count(athlete, "SELECT version FROM friendships WHERE athlete_id = ? AND friend_id = ?", athlete, friend);
    }

    @Test
    void whatEachSees() {
        var ada = athlete();
        var ben = athlete();
        var asked = yes(ada, ben);
        Contract.fits("put", "/api/friends/{friendId}", asked);
        assertThat(asked.text("status")).isEqualTo("asked");
        assertThat(List.of(seen(ada, ben), seen(ben, ada))).containsExactly("asked", "asks-you");

        no(ben, ada);                                                         // declined, which isn't told
        assertThat(List.of(seen(ada, ben), seen(ben, ada))).containsExactly("asked", "not there");
        yes(ada, ben);                                                        // says what it said before
        assertThat(seen(ben, ada)).isEqualTo("not there");

        no(ada, ben);
        yes(ada, ben);                                                        // asks anew
        assertThat(seen(ben, ada)).isEqualTo("asks-you");
        long before = version(ben, ada);
        no(ben, ada);                                                         // declined again: the same answer, said later
        assertThat(seen(ben, ada)).isEqualTo("not there");
        assertThat(version(ben, ada)).isEqualTo(before);

        assertThat(yes(ben, ada).text("status")).isEqualTo("friends");
        assertThat(List.of(seen(ada, ben), seen(ben, ada))).containsExactly("friends", "friends");
        no(ada, ben);
        assertThat(List.of(seen(ada, ben), seen(ben, ada))).as("Ben's yes is older than Ada's no").containsExactly("not there", "asked");
    }

    @Test
    void friendsFirstThenWhoAsksThenWhoWasAsked() {
        var ada = athlete();
        var friend = athlete();
        var asks = athlete();
        var asked = athlete();
        yes(ada, asked);
        yes(asks, ada);
        api.friends(ada, friend);
        assertThat(api.get(ada, "/api/friends").body().get("items").valueStream().map(f -> f.at("/athlete/athleteId").asString()))
                .containsExactly(friend, asks, asked);
    }

    @Test
    void whatIsRefused() {
        var ada = athlete();
        api.put(ada, "/api/friends/" + ada, null).isInvalid("friendId");
        api.put(ada, "/api/friends/nobody-there", null).isProblem(404, "not-found");
        api.delete(ada, "/api/friends/nobody-there").isProblem(404, "not-found");
        no(ada, athlete());
    }

    /** The version goes up with every change of the answer, and only then. */
    @Test
    void versionsCountChanges() {
        var ada = athlete();
        var ben = athlete();
        yes(ada, ben);
        long first = version(ada, ben);
        yes(ada, ben);
        assertThat(version(ada, ben)).isEqualTo(first);
        no(ada, ben);
        long second = version(ada, ben);
        assertThat(second).isGreaterThan(first);
        no(ada, ben);
        assertThat(version(ada, ben)).isEqualTo(second);
        yes(ada, ben);
        assertThat(version(ada, ben)).isGreaterThan(second);
    }

    /** Both accept at the same moment: at least one of them is told that they are friends. */
    @RepeatedTest(5)
    void bothAtOnce() {
        var ada = athlete();
        var ben = athlete(ada, false);
        assertThat(Together.run(2, i -> i == 0 ? yes(ada, ben) : yes(ben, ada)).stream().map(a -> a.text("status"))).contains("friends");
        assertThat(seen(ada, ben)).isEqualTo("friends");
    }
}
