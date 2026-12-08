package com.engineeringwithspringboot.elasticsearch.sync;

/**
 * Test-only seam: called just before a book version is sent to Elasticsearch, so a test can crash or
 * pause that write. The application defines no bean for it; only the contract tests do.
 */
public interface IndexingHook {

    void beforeIndex(long bookId, long version);
}
