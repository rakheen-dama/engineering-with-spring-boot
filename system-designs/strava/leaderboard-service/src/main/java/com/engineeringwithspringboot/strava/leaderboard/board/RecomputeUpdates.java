package com.engineeringwithspringboot.strava.leaderboard.board;

import com.engineeringwithspringboot.strava.leaderboard.effort.Effort;
import com.engineeringwithspringboot.strava.leaderboard.effort.Efforts;

/**
 * Episode 11b's fix, after Strava's segment leaderboards: an event only says that something about an activity changed.
 * The athlete's totals are computed again from the saved efforts and written as they are, so any event can be
 * repeated. The boards the activity was on before are included: a run corrected to a ride leaves the runs.
 *
 * <p>The boards are written before the transaction commits. If it fails after that, the event comes again and finds
 * {@code before} unchanged; committing first would leave a crash in between with no memory of the old board.
 */
public class RecomputeUpdates implements BoardUpdates {

    private final Boards boards;
    private final Efforts efforts;

    public RecomputeUpdates(Boards boards, Efforts efforts) {
        this.boards = boards;
        this.efforts = efforts;
    }

    @Override
    public void apply(Effort before, Effort event) {
        if (before != null) {
            recompute(before);
        }
        recompute(event);
    }

    private void recompute(Effort effort) {
        for (var region : Boards.regions(effort)) {
            var country = region.equals(Boards.WORLD) ? null : region;
            boards.set(boards.total(effort.type(), region), effort.athleteId(),
                    efforts.total(effort.athleteId(), effort.type(), country, null));
            if (boards.keeps(effort.day())) {
                var day = boards.day(effort.type(), region, effort.day());
                boards.set(day, effort.athleteId(),
                        efforts.total(effort.athleteId(), effort.type(), country, effort.day()));
                boards.expire(day, effort.day());
            }
        }
    }
}
