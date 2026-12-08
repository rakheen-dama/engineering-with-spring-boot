package com.engineeringwithspringboot.redis.leaderboard;

import java.util.List;

/** Episode 7: players earn points; show the top K. Reads far outnumber writes. */
public interface Leaderboard {

    void addPoints(String player, long points);

    /** Highest first. */
    List<Score> top(int k);
}
