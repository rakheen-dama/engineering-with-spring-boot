package com.engineeringwithspringboot.jobscheduler.systemtests.ep02;

/** Every time a job is due is an item of its own, sorted by that time. */
class RunsTest extends DueContract {

    @Override
    String due() {
        return "runs";
    }
}
