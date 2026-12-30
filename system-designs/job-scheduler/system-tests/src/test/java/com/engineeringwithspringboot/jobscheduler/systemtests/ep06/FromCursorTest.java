package com.engineeringwithspringboot.jobscheduler.systemtests.ep06;

/** Each shard remembers until when everything has been handed over, and the next poll begins there. */
class FromCursorTest extends CatchUpContract {

    @Override
    String catchUp() {
        return "from-cursor";
    }
}
