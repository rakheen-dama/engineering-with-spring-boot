package com.engineeringwithspringboot.jobscheduler.systemtests.ep03c;

/** The run itself looks, when it starts, by taking the job's lock. */
class AtStartTest extends OverlapContract {

    @Override
    String overlap() {
        return "at-start";
    }
}
