package com.engineeringwithspringboot.scalingwrites.sharding;

/**
 * Episode 7: grow from the current number of shards to {@code targetShards} while the app keeps
 * reading and writing. Beans named by URL key ({@code ?strategy=slot-migration}).
 */
public interface ReshardStrategy {

    void reshard(int targetShards);
}
