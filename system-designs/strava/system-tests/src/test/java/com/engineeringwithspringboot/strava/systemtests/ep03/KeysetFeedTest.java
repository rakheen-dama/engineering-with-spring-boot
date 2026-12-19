package com.engineeringwithspringboot.strava.systemtests.ep03;

/** "What comes after this activity" stays the same place, whatever is added above. */
class KeysetFeedTest extends FeedContract {

    @Override
    String feed() {
        return "keyset";
    }
}
