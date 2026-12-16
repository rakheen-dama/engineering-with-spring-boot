package com.engineeringwithspringboot.youtube.video.upload;

import java.util.UUID;

/**
 * Test seams: the system tests register an implementation to hold the abandoned-upload sweep after it read a stale
 * upload (so a completion can claim it in between) and to make an abort fail. In the app, none.
 */
public interface UploadHooks {

    UploadHooks NONE = new UploadHooks() {
    };

    /** The sweep read this upload as stale and is about to abandon it. May block. */
    default void beforeAbandon(UUID videoId) throws InterruptedException {
    }

    /** The sweep is about to abort an abandoned upload's parts. May throw, as a storage outage would. */
    default void beforeAbort(UUID videoId) {
    }
}
