package com.engineeringwithspringboot.strava.leaderboard.board;

import com.engineeringwithspringboot.strava.leaderboard.effort.Effort;

/**
 * Episode 11b's ❌ option, the source's {@code ZINCRBY}: add the activity's metres when it is saved, take them off when
 * it is deleted. Every event moves the score, so an event that comes twice counts twice, and a run corrected to a ride
 * is added to the rides and never leaves the runs.
 */
public class IncrementUpdates implements BoardUpdates {

    private final Boards boards;

    public IncrementUpdates(Boards boards) {
        this.boards = boards;
    }

    @Override
    public void apply(Effort before, Effort event) {
        long metres = event.counts() ? event.metres() : -event.metres();
        for (var region : Boards.regions(event)) {
            boards.add(boards.total(event.type(), region), event.athleteId(), metres);
            if (boards.keeps(event.day())) {
                var day = boards.day(event.type(), region, event.day());
                boards.add(day, event.athleteId(), metres);
                boards.expire(day, event.day());
            }
        }
    }
}
