package com.engineeringwithspringboot.jobscheduler.systemtests.ep04b;

/** The queue keeps each message hidden until its second. */
class DelayedTest extends WaitingContract {

    @Override
    String waiting() {
        return "delayed";
    }
}
