package com.engineeringwithspringboot.jobscheduler.systemtests.ep07b;

import org.junit.jupiter.api.Tag;

/** ❌ Three watchers so that one may fail, and three messages for every run. */
@Tag("known-broken")
class AllReadAllTest extends WatchersContract {

    @Override
    String watchers() {
        return "all-read-all";
    }
}
