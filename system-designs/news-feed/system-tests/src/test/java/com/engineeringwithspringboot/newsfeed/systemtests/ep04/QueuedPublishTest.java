package com.engineeringwithspringboot.newsfeed.systemtests.ep04;

/** The post is saved and answered; workers take it from a queue. */
class QueuedPublishTest extends PostingContract {

    @Override
    String publish() {
        return "stream";
    }
}
