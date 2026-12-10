package com.engineeringwithspringboot.datamodeling.sharding;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class BySellerTest extends ShardKeyContractTest {

    @Override
    protected String strategy() {
        return "by-seller";
    }

    /** The trade-off by-seller makes, recorded rather than hidden: a query across sellers asks every shard. */
    @Test
    void newestListingsAnywhereAskEveryShard() {
        long[] before = shards.readsSoFar();
        var newest = listings.newestAnywhere(20);

        assertThat(newest).hasSize(20);
        assertThat(shardsReadSince(before)).isEqualTo(Shards.COUNT);
    }
}
