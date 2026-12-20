package com.engineeringwithspringboot.showcase.strava.activity.activities;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.strava.activity.support.ActivityTest;
import com.engineeringwithspringboot.showcase.strava.activity.support.Api;
import com.engineeringwithspringboot.showcase.strava.activity.support.Contract;
import com.engineeringwithspringboot.showcase.strava.activity.support.Recording;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import org.junit.jupiter.api.Test;

class FeedTest extends ActivityTest {

    /** Ben scrolls through his friends' last forty activities while they go on saving: each once, newest first. */
    @Test
    void everyActivityIsShownOnceWhileFriendsKeepSaving() {
        var ben = athlete();
        var friends = new ArrayList<String>();
        for (int i = 0; i < 5; i++) {
            friends.add(athlete());
            api.friends(ben, friends.get(i));
        }
        var start = hoursAgo(20);
        var newestFirst = new ArrayList<String>();
        for (int i = 0; i < 40; i++) {
            newestFirst.addFirst(save(friends.get(i % 5), start.plusSeconds(60L * i)));
        }
        api.save(athlete(), Recording.run(1, 3, start));                                  // a stranger's
        var shown = new ArrayList<String>();
        String cursor = null;
        int more = 40;
        do {
            var page = api.get(ben, "/api/feed?limit=7" + (cursor == null ? "" : "&cursor=" + cursor)).ok();
            Contract.fits("get", "/api/feed", page);
            assertThat(page.fact("shards-asked")).matches("5 friends on [1-4] of 4 shards");
            shown.addAll(page.ids());
            cursor = page.text("nextCursor");
            save(friends.get(more % 5), start.plusSeconds(60L * more++));
        } while (cursor != null && shown.size() < 100);
        assertThat(shown).containsExactlyElementsOf(newestFirst);
        assertThat(api.get(friends.getFirst(), "/api/feed?of=me&limit=50").ids()).hasSizeBetween(8, 10);
    }

    private String save(String athlete, Instant at) {
        var run = Recording.run(3, 2, at);
        api.save(athlete, run);
        return run.id().toString();
    }

    /** Two friends may have an activity with the same id that ended at the same moment; a page may end between the two. */
    @Test
    void theSameIdAndEndTwiceIsTwoActivities() {
        var ben = athlete();
        var one = athlete();
        var two = athlete(one, true);
        var three = athlete(one, false);
        var run = Recording.run(4, 3, hoursAgo(2));
        for (var friend : List.of(one, two, three)) {
            api.friends(ben, friend);
            api.save(friend, run);
        }
        var seen = new ArrayList<String>();
        String cursor = null;
        for (int page = 0; page < 3; page++) {
            var answer = api.get(ben, "/api/feed?limit=1" + (cursor == null ? "" : "&cursor=" + cursor)).ok();
            seen.add(answer.body().at("/items/0/athlete/athleteId").asString());
            cursor = answer.text("nextCursor");
        }
        assertThat(seen).containsExactlyInAnyOrder(one, two, three);
        assertThat(cursor).isNull();
    }

    @Test
    void whoIsAlone() {
        var ada = athlete();
        var nobody = api.get(ada, "/api/feed").ok();
        assertThat(nobody.ids()).isEmpty();
        assertThat(nobody.fact("shards-asked")).isEqualTo("0 friends on 0 of 4 shards");
        assertThat(api.get(ada, "/api/feed?of=me").ok().text("nextCursor")).isNull();
        var ben = athlete();
        api.put(ada, "/api/friends/" + ben, null).ok();
        api.save(ben, Recording.run(5, 3, hoursAgo(1)));
        assertThat(api.get(ada, "/api/feed").ids()).as("only asked").isEmpty();
    }

    @Test
    void whatIsRefused() {
        var ada = athlete();
        api.get(ada, "/api/feed?limit=0").isInvalid("limit");
        api.get(ada, "/api/feed?limit=51").isInvalid("limit");
        api.get(ada, "/api/feed?limit=x").isInvalid("limit");
        api.get(ada, "/api/feed?of=everybody").isInvalid("of");
        api.get(ada, "/api/feed?cursor=" + "a".repeat(201)).isInvalid("cursor");
        for (var position : List.of("nonsense", "99999999999999999999|01a23067-3580-7000-8000-00000000a0da|ada",
                "2026-13-45T00:00:00Z|01a23067-3580-7000-8000-00000000a0da|ada", "1|1-1-1-1-1|ada", "1|01a23067-3580-7000-8000-00000000a0da|A")) {
            api.get(ada, "/api/feed?cursor=" + Base64.getUrlEncoder().withoutPadding().encodeToString(position.getBytes(StandardCharsets.UTF_8)))
                    .isInvalid("cursor");
        }
        api.get(ada, "/api/feed?cursor=***").isInvalid("cursor");
    }

    /** Whoever of the two withdraws: neither sees the other's activities any more. */
    @Test
    void whoeverWithdrawsBothFeedsAreWithoutTheOther() {
        for (boolean adaWithdraws : new boolean[] {true, false}) {
            var ada = athlete();
            var ben = athlete();
            api.friends(ada, ben);
            api.save(ada, Recording.run(6, 3, hoursAgo(2)));
            api.save(ben, Recording.run(7, 3, hoursAgo(1)));
            assertThat(List.of(ada, ben)).allSatisfy(one -> assertThat(api.get(one, "/api/feed").ids()).hasSize(1));
            api.delete(adaWithdraws ? ada : ben, "/api/friends/" + (adaWithdraws ? ben : ada)).ok();
            assertThat(List.of(ada, ben)).allSatisfy(one -> {
                var feed = api.get(one, "/api/feed").ok();
                assertThat(feed.ids()).as("%s's feed, withdrawn by %s", one, adaWithdraws ? "Ada" : "Ben").isEmpty();
                assertThat(feed.fact("shards-asked")).isEqualTo("0 friends on 0 of 4 shards");
            });
        }
    }

    /** The feed's own query, deep in the past of three friends on one shard: a page's worth of each, from the index. */
    @Test
    void aDeepPageReadsNoMoreThanTheFirst() {
        var first = athlete();
        var friends = List.of(first, athlete(first, true), athlete(first, true));
        var db = shard(first).db();
        db.sql("""
                INSERT INTO activities (athlete_id, id, type, state, states, started_at, ended_at, distance_m, moving_s, elapsed_s, points,
                                        country, outline)
                SELECT friend, gen_random_uuid(), 'RUN', 'COMPLETE', '[]', now(), now() - n * interval '1 minute', 1, 1, 1, 0, 'GB',
                       '{"lat":[],"lon":[]}'
                FROM unnest(?::text[]) friend, generate_series(1, 3000) n""").param(friends.toArray(String[]::new)).update();
        db.sql("ANALYZE activities").update();
        int limit = 11;
        var plan = Api.JSON.readTree(db.sql("EXPLAIN (ANALYZE, TIMING OFF, FORMAT JSON) " + Feed.NEWEST)
                .param("ids", friends.toArray(String[]::new)).param("at", Timestamp.from(Instant.now().minusSeconds(60 * 1_500)))
                .param("id", Recording.id(Instant.now())).param("athlete", "x").param("limit", limit).query(String.class).single());
        var reads = plan.findParents("Relation Name").stream().filter(n -> n.get("Relation Name").asString().equals("activities")).toList();
        assertThat(reads).isNotEmpty().allSatisfy(read -> {
            assertThat(read.path("Index Name").asString("none")).as("%s", read).isEqualTo("activities_feed");
            double rows = read.get("Actual Rows").asDouble() + read.path("Rows Removed by Filter").asDouble(0);
            assertThat(rows * read.get("Actual Loops").asDouble()).as("rows read for 3 friends").isLessThanOrEqualTo(3 * (limit + 2));
        });
    }
}
