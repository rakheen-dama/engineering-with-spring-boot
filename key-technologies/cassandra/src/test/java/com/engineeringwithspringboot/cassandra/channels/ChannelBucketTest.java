package com.engineeringwithspringboot.cassandra.channels;

class ChannelBucketTest extends ChannelHistoryContractTest {

    @Override
    protected String strategy() {
        return "channel-bucket";
    }
}
