package com.engineeringwithspringboot.strava.systemtests.ep11b;

/** An event only says which athlete to add up again. */
class RecomputeUpdatesTest extends BoardUpdatesContract {

    @Override
    String apply() {
        return "recompute";
    }
}
