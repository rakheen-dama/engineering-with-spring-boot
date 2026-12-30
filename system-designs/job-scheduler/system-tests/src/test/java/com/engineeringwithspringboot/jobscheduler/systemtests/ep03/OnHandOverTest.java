package com.engineeringwithspringboot.jobscheduler.systemtests.ep03;

/** The next run is written when the last one is handed over, whatever becomes of that. */
class OnHandOverTest extends NextRunContract {

    @Override
    String nextRun() {
        return "on-hand-over";
    }
}
