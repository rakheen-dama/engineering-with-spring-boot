package com.engineeringwithspringboot.scalingwrites.live;

/**
 * Episode 9: how a like on a live-stream comment travels to the database and back out to every
 * viewer. Beans named by URL key ({@code ?strategy=live-hierarchical}).
 */
public interface LiveLikesStrategy {

    /** Returns once the like is durably queued. */
    void like(long commentId);

    /** The topic the single root merger reads for this strategy: its input is what we measure. */
    String rootTopic();
}
