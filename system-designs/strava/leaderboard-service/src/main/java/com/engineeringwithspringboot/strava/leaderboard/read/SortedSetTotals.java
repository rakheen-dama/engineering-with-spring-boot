package com.engineeringwithspringboot.strava.leaderboard.read;

import com.engineeringwithspringboot.strava.leaderboard.board.Boards;
import com.engineeringwithspringboot.strava.leaderboard.board.Entry;
import java.util.List;

/** Episode 11's fix: a sorted set kept in order as events come in. A read takes the first k and touches no row. */
public class SortedSetTotals implements Totals {

    private final Boards boards;

    public SortedSetTotals(Boards boards) {
        this.boards = boards;
    }

    @Override
    public List<Entry> top(String type, String region, int k) {
        return boards.top(boards.total(type, region), k);
    }
}
