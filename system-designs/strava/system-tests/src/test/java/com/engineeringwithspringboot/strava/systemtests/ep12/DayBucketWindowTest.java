package com.engineeringwithspringboot.strava.systemtests.ep12;

/** Seven boards, merged inside Redis once for all the readers of the next few seconds. */
class DayBucketWindowTest extends WindowContract {

    @Override
    String window() {
        return "day-buckets";
    }
}
