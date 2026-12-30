package com.engineeringwithspringboot.uber.systemtests.ep06;

import com.engineeringwithspringboot.uber.systemtests.support.Service;
import com.engineeringwithspringboot.uber.systemtests.support.SystemUnderTest;

/** The queue hands each ride to a workflow and is done with it. */
class CommitAfterStartTest extends SurgeContract {

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.MATCHING, "matching.intake", "commit-after-start");
    }
}
