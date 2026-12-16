package com.engineeringwithspringboot.youtube.systemtests.ep09;

import org.junit.jupiter.api.Tag;

/** ❌ The report that arrives last wins: a late one puts the viewer back where they were minutes ago. */
@Tag("known-broken")
class LastArrivalTest extends ProgressOrderContract {

    @Override
    protected String order() {
        return "last-arrival";
    }
}
