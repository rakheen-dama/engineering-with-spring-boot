package com.engineeringwithspringboot.redis.leaderboard;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class ScanSortLeaderboardTest extends LeaderboardContractTest {

    @Override
    protected String strategy() {
        return "scan-sort";
    }
}
