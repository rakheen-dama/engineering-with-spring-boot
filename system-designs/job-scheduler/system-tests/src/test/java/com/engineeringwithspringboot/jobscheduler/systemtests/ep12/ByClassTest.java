package com.engineeringwithspringboot.jobscheduler.systemtests.ep12;

/** Two slots for quick tasks and two for slow ones, each with a queue of their own. */
class ByClassTest extends QueuesContract {

    @Override
    String queues() {
        return "by-class";
    }
}
