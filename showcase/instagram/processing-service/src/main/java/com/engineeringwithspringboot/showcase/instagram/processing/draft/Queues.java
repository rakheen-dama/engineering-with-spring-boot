package com.engineeringwithspringboot.showcase.instagram.processing.draft;

/** Temporal's task queues (contracts/media.md, "The workflow"). */
public final class Queues {

    /** The runs themselves, and the tasks that only talk. */
    public static final String STEPS = "steps";

    /** One task for each photo. Apart from videos, so that a photo waits behind other photos only. */
    public static final String PHOTOS = "photos";

    public static final String VIDEOS = "videos";

    private Queues() {
    }
}
