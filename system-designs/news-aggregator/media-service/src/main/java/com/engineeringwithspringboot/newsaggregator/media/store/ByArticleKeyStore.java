package com.engineeringwithspringboot.newsaggregator.media.store;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * ❌ Episode 7b. Object storage, served through the edge cache, at a key named after the article:
 * {@code thumbs/<article>/<size>.jpg}, cacheable for a day. When the publisher replaces the image, the new
 * thumbnails overwrite the old ones at the same URLs, and the edge (and every browser) keeps serving the old
 * image until its copy expires.
 */
@Component
@ConditionalOnProperty(name = "media.store", havingValue = "by-article-key")
class ByArticleKeyStore implements ThumbnailStore {

    private final Bucket bucket;

    ByArticleKeyStore(Bucket bucket) {
        this.bucket = bucket;
    }

    @Override
    public Map<String, String> save(UUID articleId, String contentHash, Map<String, byte[]> sizes) {
        var urls = new LinkedHashMap<String, String>();
        sizes.forEach((size, bytes) -> urls.put(size,
                bucket.put("thumbs/" + articleId + "/" + size + ".jpg", bytes, "public, max-age=86400").toString()));
        return urls;
    }
}
