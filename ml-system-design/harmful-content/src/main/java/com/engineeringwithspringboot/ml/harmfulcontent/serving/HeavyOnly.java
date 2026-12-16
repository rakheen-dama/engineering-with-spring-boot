package com.engineeringwithspringboot.ml.harmfulcontent.serving;

import com.engineeringwithspringboot.ml.harmfulcontent.model.FeatureParams;
import com.engineeringwithspringboot.ml.harmfulcontent.model.HarmHead;
import com.engineeringwithspringboot.ml.harmfulcontent.store.Post;
import org.springframework.stereotype.Component;

/** ❌ Every score request runs the heavy model: right, and the most expensive way to be right. */
@Component("heavy-only")
class HeavyOnly implements Scoring {

    private final HarmHead head;
    private final FeatureParams params;

    HeavyOnly(HarmHead head, FeatureParams params) {
        this.head = head;
        this.params = params;
    }

    @Override
    public Score score(Post post, float[] other, RemovalThreshold threshold, EmbeddingSource embeddings) {
        return new Score(head.harmLogit(embeddings.embedding(post), other), threshold.of(params.thresholds()), true,
                false);
    }
}
