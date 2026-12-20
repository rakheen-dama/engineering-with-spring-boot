package com.engineeringwithspringboot.newsfeed.systemtests.ep05;

/** An item per reader and post. */
class EntriesLayoutTest extends FeedEntryContract {

    @Override
    String layout() {
        return "entries";
    }
}
