package com.engineeringwithspringboot.jobscheduler.systemtests.ep04;

/** And whoever creates a job that is due before the next poll sends it straight away. */
class LookAheadAndDirectTest extends DispatchContract {

    @Override
    String dispatch() {
        return "look-ahead-and-direct";
    }
}
