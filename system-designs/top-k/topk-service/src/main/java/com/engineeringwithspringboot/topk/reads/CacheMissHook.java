package com.engineeringwithspringboot.topk.reads;

/**
 * Test seam (episode 2): runs after a cache-aside read missed, before it asks counter-service. A contract holds every
 * reader here until all have missed, building the window-rollover stampede on purpose instead of hoping for it.
 */
public interface CacheMissHook {

    void afterMiss(String key);
}
