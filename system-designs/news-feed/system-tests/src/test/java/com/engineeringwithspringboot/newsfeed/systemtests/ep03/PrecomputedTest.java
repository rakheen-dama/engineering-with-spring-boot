package com.engineeringwithspringboot.newsfeed.systemtests.ep03;

/** The page was put together when the posts were made. */
class PrecomputedTest extends PageCostContract {

    @Override
    String build() {
        return "precomputed";
    }
}
