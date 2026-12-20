package com.engineeringwithspringboot.newsfeed.systemtests.measure;

class PrecomputedPageSweepTest extends PageSweep {

    @Override
    String build() {
        return "precomputed";
    }
}
