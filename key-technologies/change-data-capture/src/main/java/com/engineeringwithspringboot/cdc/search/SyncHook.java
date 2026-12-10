package com.engineeringwithspringboot.cdc.search;

/**
 * Test-only seam: called right before a product version is written to Elasticsearch, by every strategy.
 * The test bean can throw here to simulate the process dying between Postgres and Elasticsearch.
 */
public interface SyncHook {

    void beforeIndex(String index, long productId, long version);
}
