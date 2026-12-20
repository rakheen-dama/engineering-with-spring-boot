package com.engineeringwithspringboot.newsfeed.systemtests.ep04b;

/** Saving the post also wrote its change record, and the relay finds it after the restart. */
class StreamPublishTest extends CrashAfterSaveContract {

    @Override
    String publish() {
        return "stream";
    }
}
