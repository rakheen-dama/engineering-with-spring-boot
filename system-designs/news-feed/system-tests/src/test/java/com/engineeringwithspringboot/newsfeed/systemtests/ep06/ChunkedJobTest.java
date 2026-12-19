package com.engineeringwithspringboot.newsfeed.systemtests.ep06;

/** The message is dealt out in chunks of followers, on a queue of their own. */
class ChunkedJobTest extends LargeFanoutContract {

    @Override
    String jobs() {
        return "chunks";
    }
}
