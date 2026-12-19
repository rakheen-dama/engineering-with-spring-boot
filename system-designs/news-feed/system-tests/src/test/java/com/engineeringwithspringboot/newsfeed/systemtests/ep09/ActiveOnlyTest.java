package com.engineeringwithspringboot.newsfeed.systemtests.ep09;

/** Copies only for those who were here in the last 30 days; the others' feeds are built when they return. */
class ActiveOnlyTest extends AbsentReaderContract {

    @Override
    String fanoutTo() {
        return "active-only";
    }
}
