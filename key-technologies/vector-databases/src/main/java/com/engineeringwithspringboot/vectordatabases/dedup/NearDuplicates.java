package com.engineeringwithspringboot.vectordatabases.dedup;

import com.engineeringwithspringboot.vectordatabases.db.Query;

/**
 * Episode 9b: before a new listing goes live, find up to k existing listings within {@code maxDistance} of it: the
 * likely duplicates. Usually there are none, or one.
 */
public interface NearDuplicates {

    Query within(String vector, double maxDistance, int k);
}
