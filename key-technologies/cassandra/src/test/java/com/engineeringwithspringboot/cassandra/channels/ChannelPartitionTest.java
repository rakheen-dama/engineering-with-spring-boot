package com.engineeringwithspringboot.cassandra.channels;

import org.junit.jupiter.api.Tag;

/** Episode 9 ❌: one partition per channel grows with the channel: 60 days of a busy channel is past the budget. */
@Tag("known-broken")
class ChannelPartitionTest extends ChannelHistoryContractTest {

    @Override
    protected String strategy() {
        return "channel-partition";
    }
}
