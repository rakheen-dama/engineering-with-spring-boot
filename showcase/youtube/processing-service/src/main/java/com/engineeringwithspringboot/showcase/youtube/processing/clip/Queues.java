package com.engineeringwithspringboot.showcase.youtube.processing.clip;

/** Temporal's task queues (contracts/README.md, "Runs in Temporal"). */
public final class Queues {

    /** The runs themselves, and the tasks that only wait for somebody's answer. */
    public static final String CLIPS = "clips";

    /** The tasks that run ffmpeg: a worker takes as many at once as it has transcoding slots. */
    public static final String MEDIA = "clips-media";

    private Queues() {
    }
}
