package com.engineeringwithspringboot.jobscheduler.systemtests.ep05;

/** What isn't marked is sent again: twice now and then, never not at all. */
class SendThenMarkTest extends HandOverContract {

    @Override
    String handOver() {
        return "send-then-mark";
    }
}
