package com.engineeringwithspringboot.strava.live;

/** Episode 8's ❌ option: the route so far, every time. The n-th poll sends n points, so a run sends about n² / 2. */
class FullRoutePoll implements Poll {

    @Override
    public long after(long since) {
        return 0;
    }
}
