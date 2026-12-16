package com.engineeringwithspringboot.newsaggregator.media.store;

import java.util.Map;
import java.util.UUID;

/** Episode 7b: where an article's thumbnails are kept, and the URLs readers load them from. */
public interface ThumbnailStore {

    /**
     * Stores the sizes of one image of an article; returns size name to URL.
     *
     * @param contentHash sha256 (hex) of the original image's bytes
     */
    Map<String, String> save(UUID articleId, String contentHash, Map<String, byte[]> sizes);
}
