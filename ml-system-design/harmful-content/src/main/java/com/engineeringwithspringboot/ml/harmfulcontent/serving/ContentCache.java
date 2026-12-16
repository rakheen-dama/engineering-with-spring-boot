package com.engineeringwithspringboot.ml.harmfulcontent.serving;

import com.engineeringwithspringboot.ml.harmfulcontent.model.ContentEncoder;
import com.engineeringwithspringboot.ml.harmfulcontent.store.Floats;
import com.engineeringwithspringboot.ml.harmfulcontent.store.OnlineStore;
import com.engineeringwithspringboot.ml.harmfulcontent.store.Post;
import org.springframework.stereotype.Component;

/**
 * For a given encoder the embedding depends only on the content, so cache it under the encoder's version and a hash
 * of the content's bytes (SHA-256 of the text and image vectors). A re-score reuses it, and so does every repost of the
 * same bytes; a new encoder starts a new cache. Two first requests for the same content at the same moment may both
 * run the encoder; the result is the same either way.
 */
@Component("content-cache")
class ContentCache implements EmbeddingSource {

    private final ContentEncoder encoder;
    private final OnlineStore store;

    ContentCache(ContentEncoder encoder, OnlineStore store) {
        this.encoder = encoder;
        this.store = store;
    }

    @Override
    public float[] embedding(Post post) {
        String hash = encoder.version() + ":" + hash(post);
        float[] cached = store.cachedEmbedding(hash);
        if (cached != null) return cached;
        float[] embedding = encoder.encode(post.text(), post.image());
        store.cacheEmbedding(hash, embedding);
        return embedding;
    }

    static String hash(Post post) {
        return ContentEncoder.sha256(Floats.bytes(post.text(), post.image()));
    }
}
