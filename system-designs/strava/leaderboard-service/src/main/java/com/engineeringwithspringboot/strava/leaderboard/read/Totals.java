package com.engineeringwithspringboot.strava.leaderboard.read;

import com.engineeringwithspringboot.strava.leaderboard.board.Entry;
import java.util.List;

/** Episode 11: the all-time board of a type in a region, the furthest first. */
public interface Totals {

    List<Entry> top(String type, String region, int k);
}
