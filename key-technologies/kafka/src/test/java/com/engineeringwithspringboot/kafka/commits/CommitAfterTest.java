package com.engineeringwithspringboot.kafka.commits;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class CommitAfterTest extends CommitTimingContractTest {

    @Override
    protected String strategy() {
        return "commit-after";
    }
}
