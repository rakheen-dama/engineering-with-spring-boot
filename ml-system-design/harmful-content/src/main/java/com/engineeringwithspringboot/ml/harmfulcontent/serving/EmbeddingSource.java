package com.engineeringwithspringboot.ml.harmfulcontent.serving;

import com.engineeringwithspringboot.ml.harmfulcontent.store.Post;

/** Episode 11b: where the heavy model's content embedding comes from. Beans named by their key (?embeddings=). */
public interface EmbeddingSource {

    float[] embedding(Post post);
}
