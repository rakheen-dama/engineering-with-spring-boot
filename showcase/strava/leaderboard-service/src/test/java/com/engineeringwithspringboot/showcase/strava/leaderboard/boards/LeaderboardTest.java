package com.engineeringwithspringboot.showcase.strava.leaderboard.boards;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.strava.leaderboard.support.BoardTest;
import com.engineeringwithspringboot.showcase.strava.leaderboard.support.Contract;
import com.engineeringwithspringboot.showcase.strava.leaderboard.support.Together;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Random;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Boards after the events of ordinary days, against the sums in Postgres. */
class LeaderboardTest extends BoardTest {

    private final String here = country();

    @BeforeEach
    void whole() {
        awaitBuilt();
    }

    /** SortedSetTotals and DayBucketWindow: 300 activities of 30 athletes over 40 days, in three countries. */
    @Test
    void everyBoardIsTheSum() {
        var there = country();
        var random = new Random(7);
        var athletes = new ArrayList<String>();
        for (int i = 0; i < 30; i++) {
            athletes.add(somebody("a"));
        }
        for (int i = 0; i < 300; i++) {
            int who = random.nextInt(30);
            send(activity(athletes.get(who), who % 3 == 0 ? here : there, random.nextBoolean() ? "RUN" : "RIDE", random.nextInt(40),
                    1 + random.nextInt(20) * 500L));
        }
        awaitApplied();
        boardsAreTrue("world", here, there);
    }

    /** Done on one day, uploaded on another: it counts for the day it ended on, and leaves every window with it. */
    @Test
    void theEdgesOfTheWindows() {
        var daysAgo = new int[] {0, 1, 6, 7, 29, 30, 31, 400, -1};
        for (int days : daysAgo) {
            send(activity("d" + (days + 1) + "-" + here.toLowerCase(), here, "RUN", days, 100 + days));
        }
        awaitApplied();
        assertThat(places(board("nobody", "RUN", here, "day", 100))).extracting(Place::metres).containsExactly(100L);
        assertThat(places(board("nobody", "RUN", here, "week", 100))).extracting(Place::metres).containsExactly(106L, 101L, 100L);
        assertThat(places(board("nobody", "RUN", here, "month", 100))).extracting(Place::metres)
                .containsExactly(129L, 107L, 106L, 101L, 100L);
        assertThat(places(board("nobody", "RUN", here, "all-time", 100))).hasSize(daysAgo.length);
        boardsAreTrue(here);
    }

    @Test
    void twiceLateCorrectedAndDeleted() {
        var ada = somebody("ada");
        var first = send(activity(ada, here, "RUN", 0, 479));
        var second = send(activity(ada, here, "RUN", 0, 1_000));
        send(first);
        send(second);
        awaitApplied();
        assertThat(metres("RUN", here, ada)).isEqualTo(1_479);

        var ride = send(second.as("RIDE"));
        awaitApplied();
        assertThat(metres("RUN", here, ada)).as("it has left the runs").isEqualTo(479);
        send(second);                                                           // late: an older version
        awaitApplied();
        assertThat(metres("RUN", here, ada)).isEqualTo(479);
        assertThat(metres("RIDE", here, ada)).isEqualTo(1_000);
        boardsAreTrue(here);

        send(ride.deleted());
        awaitApplied();
        assertThat(metres("RIDE", here, ada)).as("it has left the rides").isZero();
        send(ride);
        send(first.deleted());
        awaitApplied();
        assertThat(metres("RUN", here, ada)).isZero();
        assertThat(metres("RIDE", here, ada)).isZero();
        boardsAreTrue(here);
        assertThat(places(board(ada, "RUN", here, "all-time", 10))).as("0 metres: not on the board").isEmpty();
    }

    /** The same id of two athletes is two activities; and somebody who moved has their old activities on the old country's board. */
    @Test
    void sameIdAndAnotherCountry() {
        var there = country();
        var ada = somebody("ada");
        var ben = somebody("ben");
        var hers = send(activity(ada, here, "RUN", 1, 300));
        send(new Activity(hers.id(), ben, here, "RUN", hers.endedAt(), 200, "COMPLETE", 1));
        awaitApplied();
        assertThat(places(board(ben, "RUN", here, "week", 10))).containsExactly(new Place(1, ada, 300), new Place(2, ben, 200));

        send(hers.as("RIDE").from(there));
        awaitApplied();
        assertThat(places(board(ben, "RUN", here, "all-time", 10))).containsExactly(new Place(1, ben, 200));
        assertThat(places(board(ben, "RIDE", there, "all-time", 10))).containsExactly(new Place(1, ada, 300));
        boardsAreTrue(here, there);
    }

    @Test
    void placesTiesAndFacts() {
        for (var name : new String[] {"a", "b", "c"}) {
            send(activity(name + "-" + here.toLowerCase(), here, "RIDE", 2, name.equals("a") ? 900 : 500));
        }
        awaitApplied();
        var last = "b-" + here.toLowerCase();
        var direct = board(last, "RIDE", here, "all-time", 1);
        Contract.fits("get", "/api/leaderboards/{type}", direct);
        assertThat(places(direct)).extracting(Place::athlete).containsExactly("a-" + here.toLowerCase());
        assertThat(place(direct.body().required("me"))).as("below the limit; c sorts later, so it is ahead").isEqualTo(new Place(3, last, 500));
        assertThat(direct.body().required("facts").toString())
                .isEqualTo("[{\"key\":\"board-direct\",\"text\":\"board read as it stands, kept up with every event\"}]");
        assertThat(board("nobody", "RIDE", here, "all-time", 1).body().required("me").isNull()).isTrue();

        var merged = board(last, "RIDE", here, "month", 100);
        Contract.fits("get", "/api/leaderboards/{type}", merged);
        assertThat(place(merged.body().required("me"))).isEqualTo(new Place(3, last, 500));
        assertThat(merged.body().at("/facts/0/key").asString()).isEqualTo("board-merged");
        assertThat(merged.body().at("/facts/0/text").asString()).matches("board merged from 30 days, [0-4] s ago");
        assertThat(merged.text("window")).isEqualTo("month");
        assertThat(api.get(last, "/api/leaderboards/RIDE").body().required("region").asString()).isEqualTo("world");
    }

    /** Of many readers one merges. A read never touches Postgres, see PostgresAwayTest. */
    @Test
    void manyReadersOneMerge() {
        send(activity(somebody("ada"), here, "RUN", 3, 500));
        awaitApplied();
        long before = merges();
        var answers = Together.run(40, _ -> board("nobody", "RUN", here, "week", 10));
        assertThat(answers).allSatisfy(answer -> assertThat(places(answer)).hasSize(1));
        assertThat(merges() - before).as("merges for 40 readers").isBetween(1L, 2L);     // 2 if it expired in between
    }

    @Test
    void dayBoardsExpireOnceNoWindowReachesThem() {
        send(activity(somebody("ada"), here, "RUN", 30, 500));
        send(activity(somebody("ada"), here, "RUN", 31, 500));
        awaitApplied();
        long left = redis().commands().pttl("board:day:RUN:" + here + ":" + today().minusDays(30));
        assertThat(left).isBetween(Duration.ofDays(1).toMillis() - 1, Duration.ofDays(2).toMillis());
        assertThat(redis().commands().exists("board:day:RUN:" + here + ":" + today().minusDays(31))).isZero();
        assertThat(redis().commands().ttl("board:total:RUN:" + here)).as("never").isEqualTo(-1);
    }

    @Test
    void refusals() {
        for (var wrong : new String[] {"SWIM", "RUN?region=gb", "RUN?region=GBR", "RUN?window=year", "RUN?window=ALL_TIME",
                "RUN?limit=0", "RUN?limit=101", "RUN?limit=x"}) {
            var reply = api.get("ada", "/api/leaderboards/" + wrong);
            isProblem(reply, 400, "invalid-request");
            Contract.fits("get", "/api/leaderboards/{type}", reply);
            assertThat(reply.body().required("errors")).hasSize(1);
        }
        isProblem(api.get(null, "/api/leaderboards/RUN"), 400, "invalid-request");
        isProblem(api.send("GET", null, "ada", "/api/leaderboards/RUN", null), 401, "caller-unknown");
        isProblem(api.get("ada", "/actuator/health"), 403, "caller-not-allowed");
        isProblem(api.get("ada", "/api/nothing"), 404, "not-found");
        isProblem(api.post("ada", "/api/leaderboards/RUN", "{}"), 405, "method-not-allowed");
    }

    private long merges() {
        return redis().commands().info("commandstats").lines().filter(line -> line.startsWith("cmdstat_zunionstore:"))
                .mapToLong(line -> Long.parseLong(line.replaceAll("^\\w+:calls=(\\d+),.*", "$1"))).findFirst().orElse(0);
    }
}
