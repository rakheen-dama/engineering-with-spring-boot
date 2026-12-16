package com.engineeringwithspringboot.youtube.video.progress;

import java.util.Optional;
import java.util.UUID;

/**
 * Episode 9: where playback positions are kept. Chosen by {@code video.progress.store}; both honour
 * {@code video.progress.order}.
 */
public interface ProgressStore {

    /** Applies a report; returns whether it changed the position (an out-of-order report doesn't, when ordered). */
    boolean report(String viewer, UUID video, Position report);

    /** Where the viewer stopped, if anywhere. */
    Optional<Position> read(String viewer, UUID video);
}
