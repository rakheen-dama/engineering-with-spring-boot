package com.engineeringwithspringboot.youtube.video.metadata;

import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;

/**
 * Episode 7: where a viewer's read of a video's metadata comes from. A popular video is read millions of times and
 * changes a handful of times (uploading, processing, ready), so a cache in front of Postgres takes almost all of it.
 * Chosen by {@code video.cache.mode}.
 */
public interface MetadataCache {

    /** The video, from the cache or from {@code load} (which reads Postgres). */
    Optional<Video> get(UUID id, Function<UUID, Optional<Video>> load);

    /** Called after a change to the video has committed. */
    void changed(UUID id);
}
