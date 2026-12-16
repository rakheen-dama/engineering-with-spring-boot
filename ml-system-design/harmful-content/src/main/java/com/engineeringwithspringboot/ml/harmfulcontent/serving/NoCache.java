package com.engineeringwithspringboot.ml.harmfulcontent.serving;

import com.engineeringwithspringboot.ml.harmfulcontent.model.ContentEncoder;
import com.engineeringwithspringboot.ml.harmfulcontent.store.Post;
import org.springframework.stereotype.Component;

/** ❌ Run the encoder every time the heavy model runs: every re-score of a post, every repost of the same bytes. */
@Component("no-cache")
class NoCache implements EmbeddingSource {

    private final ContentEncoder encoder;

    NoCache(ContentEncoder encoder) {
        this.encoder = encoder;
    }

    @Override
    public float[] embedding(Post post) {
        return encoder.encode(post.text(), post.image());
    }
}
