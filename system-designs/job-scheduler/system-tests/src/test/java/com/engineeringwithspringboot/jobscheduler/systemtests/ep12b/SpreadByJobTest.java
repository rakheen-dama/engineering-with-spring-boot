package com.engineeringwithspringboot.jobscheduler.systemtests.ep12b;

/** Somewhere in the window, and always at the same place for the same job. */
class SpreadByJobTest extends SpreadContract {

    @Override
    String spread() {
        return "by-job";
    }
}
