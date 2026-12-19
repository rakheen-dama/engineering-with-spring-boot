package com.engineeringwithspringboot.strava.systemtests.ep11b;

import org.junit.jupiter.api.Tag;

/**
 * ❌ Every event moves the score: a repeated one counts twice, a corrected one counts in both places, and a Redis
 * that lost its memory has nothing to be put right from.
 */
@Tag("known-broken")
class IncrementUpdatesTest extends BoardUpdatesContract {

    @Override
    String apply() {
        return "increment";
    }
}
