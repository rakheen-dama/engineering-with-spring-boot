package com.engineeringwithspringboot.showcase.strava.live.sessions;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.strava.live.support.Contract;
import com.engineeringwithspringboot.showcase.strava.live.support.LiveTest;
import com.engineeringwithspringboot.showcase.strava.live.support.Together;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** Who sees whom, and that nobody misses a point or gets one twice. */
class FollowingTest extends LiveTest {

    private final String ada = somebody("ada");
    private final String ben = somebody("ben");
    private final String cleo = somebody("cleo");

    @BeforeEach
    void whole() {
        awaitCopied();
    }

    @Test
    void onlyWhileBothSayYes() {
        var ride = newActivity();
        share(ada, update(ride, "RECORDING", 16, 0, 2));

        says(ben, ada, true);
        awaitApplied();
        isProblem(poll(ben, ada, null), 404, "not-live");                       // asking somebody isn't enough
        assertThat(out(ben)).isEmpty();
        says(ada, ben, true);
        awaitApplied();
        assertThat(seqs(poll(ben, ada, null))).containsExactly(0, 1);
        assertThat(out(ben)).containsExactly(ada);
        assertThat(out(ada)).as("Ben isn't out").isEmpty();
        isProblem(poll(cleo, ada, null), 404, "not-live");

        says(ada, ben, false);
        awaitApplied();
        isProblem(poll(ben, ada, null), 404, "not-live");
        assertThat(out(ben)).isEmpty();
        assertThat(seqs(poll(ada, ada, null))).as("herself, always").containsExactly(0, 1);
    }

    /** Twice, and late: the version decides, not the place in the topic. */
    @Test
    void anOlderEventDoesNotBringBackAFriend() {
        long yes = says(ada, ben, true);
        long no = says(ada, ben, false);
        says(ben, ada, true);
        says(ada, ben, true, yes);
        says(ada, ben, false, no);
        says(ada, ben, true, yes);
        share(ada, update(newActivity(), "RECORDING", 0, 0, 1));
        awaitApplied();
        isProblem(poll(ben, ada, null), 404, "not-live");
    }

    /** SinceCursorPoll: five senders at once, also sending again, while two friends poll. Each point comes to each exactly once. */
    @Test
    void everyPointOnceWhileTheyArriveInAnyOrder() {
        friends(ada, ben);
        friends(ada, cleo);
        awaitApplied();
        var ride = newActivity();
        share(ada, update(ride, "RECORDING", 0, 0, 1));
        var done = new AtomicBoolean();
        var followers = Together.start(2, i -> {
            var seen = new ArrayList<Integer>();
            JsonNode last = null;
            boolean more = true;
            while (more) {
                more = !done.get();                                             // once more after the last one
                var answer = poll(i == 0 ? ben : cleo, ada, last);
                assertThat(answer.status()).isEqualTo(200);
                seen.addAll(seqs(answer));
                last = answer.body();
            }
            return seen;
        });
        try {
            Together.run(5, sender -> {
                for (int i = 0; i < 60; i++) {
                    int from = (i * 5 + sender) * 2;
                    assertThat(share(ada, update(ride, "RECORDING", from, from, from + 3)).status()).isEqualTo(204);
                }
                return null;
            });
        } finally {
            done.set(true);
        }
        var all = IntStream.range(0, 601).boxed().toList();
        for (var seen : Together.results(followers)) {
            assertThat(seen).doesNotHaveDuplicates().containsExactlyInAnyOrderElementsOf(all);
        }
    }

    @Test
    void friendsWhoAreOut() {
        var dunja = somebody("dunja");
        var emil = somebody("emil");
        friends(ada, ben);
        friends(ada, dunja);
        friends(ada, emil);
        awaitApplied();
        var before = Instant.now().minusSeconds(60);
        var ride = newActivity();
        share(ben, update(ride, "PAUSED", 100, 0, 2));
        share(emil, update(newActivity(), "FINISHED", 5, 0, 1));
        share(cleo, update(newActivity(), "RECORDING", 5, 0, 1));

        var reply = api.get(ada, "/api/live");
        Contract.fits("get", "/api/live", reply);
        assertThat(out(ada)).containsExactly(ben, emil);
        var first = reply.body().required("items").get(0);
        assertThat(first.required("activityId").asString()).isEqualTo(ride.toString());
        assertThat(first.required("state").asString()).isEqualTo("PAUSED");
        assertThat(first.required("distanceMeters").asInt()).isEqualTo(100);
        assertThat(Instant.parse(first.required("heardAt").asString())).isAfter(before)
                .isBeforeOrEqualTo(Instant.parse(reply.text("serverTime")));
    }

    /** "No signal" is told from a pause by when the phone was last heard, also without a point. */
    @Test
    void anUpdateWithoutPointsIsHeardToo() {
        var ride = newActivity();
        share(ada, update(ride, "RECORDING", 16, 0, 2));
        var first = poll(ada, ada, null);
        Together.run(1, _ -> share(ada, update(ride, "PAUSED", 16, 0, 0)));
        var second = poll(ada, ada, first.body());
        assertThat(seqs(second)).isEmpty();
        assertThat(second.text("state")).isEqualTo("PAUSED");
        assertThat(Instant.parse(second.text("heardAt"))).isAfter(Instant.parse(first.text("heardAt")));
        assertThat(second.body().required("next")).isEqualTo(first.body().required("next"));
    }

    @Test
    void sessionsExpire() {
        share(ada, update(newActivity(), "RECORDING", 16, 0, 2));
        assertThat(ttl(ada)).allSatisfy(ttl -> assertThat(ttl).isBetween(3_500L, 3_600L));
        share(ada, update(UUID.fromString(poll(ada, ada, null).text("activityId")), "FINISHED", 16, 0, 0));
        assertThat(ttl(ada)).allSatisfy(ttl -> assertThat(ttl).isBetween(200L, Duration.ofMinutes(5).toSeconds()));
    }

    private List<Long> ttl(String athlete) {
        return List.of(redis().commands().ttl("live:session:" + athlete), redis().commands().ttl("live:points:" + athlete));
    }

    private List<String> out(String athlete) {
        var reply = api.get(athlete, "/api/live");
        assertThat(reply.status()).isEqualTo(200);
        return reply.body().required("items").valueStream().map(item -> item.required("athleteId").asString()).toList();
    }
}
