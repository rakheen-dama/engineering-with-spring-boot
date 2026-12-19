package com.engineeringwithspringboot.strava.leaderboard.board;

import com.engineeringwithspringboot.strava.leaderboard.effort.Effort;

/** Episode 11b: what an event does to the boards. */
public interface BoardUpdates {

    /**
     * Inside the transaction that saved the effort.
     *
     * @param before the effort as this service had it, or null
     * @param event  as the event has it
     */
    void apply(Effort before, Effort event);
}
