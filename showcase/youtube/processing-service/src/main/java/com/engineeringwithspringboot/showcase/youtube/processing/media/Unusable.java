package com.engineeringwithspringboot.showcase.youtube.processing.media;

/** The file can't be made into a clip, for one of the fixed reasons. What ffmpeg said about it is in the log. */
public class Unusable extends RuntimeException {

    private final Reason reason;

    public Unusable(Reason reason) {
        super(reason.key(), null, false, false);
        this.reason = reason;
    }

    public Reason reason() {
        return reason;
    }
}
