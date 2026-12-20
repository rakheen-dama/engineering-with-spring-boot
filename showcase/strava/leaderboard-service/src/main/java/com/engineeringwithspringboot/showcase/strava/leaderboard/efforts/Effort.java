package com.engineeringwithspringboot.showcase.strava.leaderboard.efforts;

import com.engineeringwithspringboot.showcase.strava.leaderboard.boards.Board;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

/** One activity, as far as a leaderboard cares. {@code counts} is false once it was deleted. */
record Effort(String athleteId, UUID activityId, String country, String type, Instant endedAt, long metres, boolean counts,
              long version) {

    /** The UTC day it was done, however late it arrived. */
    LocalDate day() {
        return LocalDate.ofInstant(endedAt, ZoneOffset.UTC);
    }

    /** Every board it is on, or would be if it counted. */
    List<Board> boards() {
        return List.of(new Board(type, Board.WORLD, null), new Board(type, country, null),
                new Board(type, Board.WORLD, day()), new Board(type, country, day()));
    }
}
