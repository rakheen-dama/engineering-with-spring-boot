package com.engineeringwithspringboot.youtube.processing;

/**
 * Test seams: the system tests register an implementation to count transcodes across instances, hold one in flight
 * (episode 4 stops the instance running it) and see which workflow runs started (episode 6). In the app, none.
 */
public interface ProcessingHooks {

    ProcessingHooks NONE = new ProcessingHooks() {
    };

    /** A workflow run started for a video (episode 6 counts them). */
    default void workflowStarted(String videoId, String workflowId) {
    }

    /** A segment transcode is about to run ffmpeg. May block; an interrupt means the worker is going away. */
    default void transcodeStarting(String videoId, int chunk, String rung) throws InterruptedException {
    }

    /** A segment transcode ended: {@code succeeded}, or it threw (retried by Temporal). */
    default void transcodeEnded(String videoId, int chunk, String rung, boolean succeeded) {
    }
}
