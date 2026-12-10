package com.engineeringwithspringboot.cdc.profiles;

/**
 * Test-only seam: called by the CDC invalidator before it deletes a cache key. The test holds it here, so the
 * gap between "the row changed" and "the cache heard about it" is wide enough to see every time.
 */
public interface InvalidationHook {

    void beforeInvalidate(long profileId);
}
