package com.engineeringwithspringboot.newsaggregator.media.store;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * ✅ Episode 7b. Object storage, served through the edge cache, at a key named after the image's content:
 * {@code thumbs/<sha256 of the original>/<size>.jpg}. A key's bytes never change, so the edge and browsers may keep
 * them for a year ({@code immutable}). A new image is a new key: the feed gets new URLs, nothing stale is served,
 * and nothing needs purging.
 */
@Component
@ConditionalOnProperty(name = "media.store", havingValue = "content-hash", matchIfMissing = true)
class ContentHashStore implements ThumbnailStore {

    private final Bucket bucket;

    ContentHashStore(Bucket bucket) {
        this.bucket = bucket;
    }

    @Override
    public Map<String, String> save(UUID articleId, String contentHash, Map<String, byte[]> sizes) {
        var urls = new LinkedHashMap<String, String>();
        sizes.forEach((size, bytes) -> urls.put(size, bucket.put("thumbs/" + contentHash + "/" + size + ".jpg", bytes,
                "public, max-age=31536000, immutable").toString()));
        return urls;
    }
}
