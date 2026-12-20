package com.engineeringwithspringboot.newsfeed.systemtests.ep11;

/** What there is, and a flag that it isn't everything. */
class PartialOnOutageTest extends OutageContract {

    @Override
    String onOutage() {
        return "partial";
    }
}
