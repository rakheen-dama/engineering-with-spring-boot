package com.engineeringwithspringboot.showcase.strava.e2e;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import tools.jackson.databind.json.JsonMapper;

/** Somebody's metres of all time on the boards. */
record Boards(Caller who) {

    /** In the world and at home, for both types. */
    record Metres(int ridesInTheWorld, int ridesAtHome, int runsInTheWorld, int runsAtHome) {

        static Metres of(int rides, int runs) {
            return new Metres(rides, rides, runs, runs);
        }
    }

    Metres metres() {
        return new Metres(board("RIDE", "world"), board("RIDE", "GB"), board("RUN", "world"), board("RUN", "GB"));
    }

    /** Waits only while the board is being put together. Anything else that isn't a board is a failure, at once. */
    private int board(String type, String region) {
        var path = "/api/leaderboards/" + type + "?region=" + region;
        var board = await().atMost(Duration.ofSeconds(30)).until(() -> who.send("GET", path, null),
                answer -> answer.statusCode() != 503 || !answer.body().contains("\"code\":\"being-rebuilt\""));
        assertThat(board.statusCode()).as("%s: %s", path, board.body()).isEqualTo(200);
        return JsonMapper.shared().readTree(board.body()).at("/me/metres").asInt(0);      // none of theirs yet: 0
    }

    void await15SecondsFor(int rides, int runs) {
        await().atMost(Duration.ofSeconds(15)).until(this::metres, Metres.of(rides, runs)::equals);
    }
}
