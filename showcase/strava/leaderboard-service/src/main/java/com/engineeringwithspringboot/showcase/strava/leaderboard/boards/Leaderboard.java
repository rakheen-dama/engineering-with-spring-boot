package com.engineeringwithspringboot.showcase.strava.leaderboard.boards;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

/** A board, the furthest first, and the caller's place on it. */
record Leaderboard(ActivityType type, String region, String window, List<Entry> entries,
                   @Schema(description = "the caller's entry, also below the limit; null if not on this board") Entry me,
                   List<Fact> facts) {

    record Entry(long rank, String athleteId, long metres) {
    }
}
