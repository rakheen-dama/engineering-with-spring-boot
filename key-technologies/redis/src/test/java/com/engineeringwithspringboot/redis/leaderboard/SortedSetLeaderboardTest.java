package com.engineeringwithspringboot.redis.leaderboard;

class SortedSetLeaderboardTest extends LeaderboardContractTest {

    @Override
    protected String strategy() {
        return "zset";
    }
}
