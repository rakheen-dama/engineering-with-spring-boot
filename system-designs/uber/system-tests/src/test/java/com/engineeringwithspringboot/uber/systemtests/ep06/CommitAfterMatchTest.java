package com.engineeringwithspringboot.uber.systemtests.ep06;

import com.engineeringwithspringboot.uber.systemtests.support.Service;
import com.engineeringwithspringboot.uber.systemtests.support.SystemUnderTest;
import org.junit.jupiter.api.Tag;

/** ❌ Nothing is forgotten, and the main gate stands in line behind the back exit. */
@Tag("known-broken")
class CommitAfterMatchTest extends SurgeContract {

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        inAThread(system);
        system.set(Service.MATCHING, "matching.intake", "commit-after-match");
    }
}
