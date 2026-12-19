package com.engineeringwithspringboot.strava.live;

/** Episode 8's fix: only what arrived since the friend's last poll. Over a run, each point is sent once. */
class SinceCursorPoll implements Poll {

    @Override
    public long after(long since) {
        return since;
    }
}
