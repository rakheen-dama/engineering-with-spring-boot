package com.engineeringwithspringboot.strava.systemtests.ep11;

/** Kept in order as activities come in: a read takes the first ten. */
class SortedSetTotalsTest extends LeaderboardReadContract {

    @Override
    String read() {
        return "sorted-set";
    }
}
