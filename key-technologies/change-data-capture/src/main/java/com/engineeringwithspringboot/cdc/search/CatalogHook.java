package com.engineeringwithspringboot.cdc.search;

/**
 * Test-only seam: called inside the repricing transaction, after the UPDATE and before COMMIT.
 * Episode 2's test holds one transaction open here to make it commit late. No production implementation.
 */
public interface CatalogHook {

    void beforeCommit(long productId, long version);
}
