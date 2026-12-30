package com.engineeringwithspringboot.jobscheduler.systemtests.ep03b;

/** The expression is worked out in the job's own time zone. */
class JobZoneTest extends ZoneContract {

    @Override
    String zone() {
        return "job";
    }
}
