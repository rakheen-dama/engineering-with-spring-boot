package com.engineeringwithspringboot.strava.systemtests.ep10;

/** The event is saved with the activity, and waits until it has been delivered. */
class OutboxPublishTest extends LeaderboardDownContract {

    @Override
    String publish() {
        return "outbox";
    }
}
