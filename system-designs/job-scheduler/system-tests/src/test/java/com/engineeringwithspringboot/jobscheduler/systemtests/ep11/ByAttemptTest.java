package com.engineeringwithspringboot.jobscheduler.systemtests.ep11;

/** Only news is written down: a later attempt, or a later step of the same one. Done is final. */
class ByAttemptTest extends OutcomesContract {

    @Override
    String outcomes() {
        return "by-attempt";
    }
}
