package com.engineeringwithspringboot.paymentsystem.systemtests.ep05;

/** Record the attempt, commit, call the network with no connection held, record the outcome. */
class RecordThenCallTest extends SlowNetworkContract {

    @Override
    protected String option() {
        return "record-then-call";
    }
}
