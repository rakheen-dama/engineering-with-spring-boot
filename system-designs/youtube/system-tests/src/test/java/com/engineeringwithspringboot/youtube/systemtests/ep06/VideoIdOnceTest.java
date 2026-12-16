package com.engineeringwithspringboot.youtube.systemtests.ep06;

/**
 * The video's id, with reuse policy Allow Duplicate Failed Only: Temporal refuses to start a completed run's id again
 * (for as long as the namespace keeps closed runs), and still lets a failed one be retried by a redelivered event.
 */
class VideoIdOnceTest extends DuplicateEventContract {

    @Override
    protected String dedupe() {
        return "video-id-once";
    }
}
