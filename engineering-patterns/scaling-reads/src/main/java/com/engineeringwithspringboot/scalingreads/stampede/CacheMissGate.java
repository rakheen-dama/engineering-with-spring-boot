package com.engineeringwithspringboot.scalingreads.stampede;

/**
 * Called by a stampede strategy right after a reader finds the cache empty, before it does anything about it. In the
 * app it does nothing. Tests replace it to hold readers there, so the interleaving a stampede needs (every reader
 * misses before anyone fills the cache) happens on every run instead of whenever the scheduler allows it: with few
 * CPUs the first reader can miss, load and fill before the others even look, and the race never happens.
 */
public interface CacheMissGate {

    void afterMiss(String cacheKey);
}
