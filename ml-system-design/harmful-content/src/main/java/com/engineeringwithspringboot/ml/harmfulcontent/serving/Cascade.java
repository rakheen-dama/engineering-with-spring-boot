package com.engineeringwithspringboot.ml.harmfulcontent.serving;

import com.engineeringwithspringboot.ml.harmfulcontent.model.FeatureParams;
import com.engineeringwithspringboot.ml.harmfulcontent.model.HarmHead;
import com.engineeringwithspringboot.ml.harmfulcontent.model.LightModel;
import com.engineeringwithspringboot.ml.harmfulcontent.store.Post;
import org.springframework.stereotype.Component;

/**
 * The light model first; only requests it can't rule out reach the heavy model. The filter is set low (99% of what
 * the heavy model removes on passes it) so it only screens out the obvious non-violations.
 */
@Component("cascade")
class Cascade implements Scoring {

    private final LightModel light;
    private final HarmHead head;
    private final FeatureParams params;

    Cascade(LightModel light, HarmHead head, FeatureParams params) {
        this.light = light;
        this.head = head;
        this.params = params;
    }

    @Override
    public Score score(Post post, float[] other, RemovalThreshold threshold, EmbeddingSource embeddings) {
        double t = threshold.of(params.thresholds());
        if (light.score(post.text(), post.image(), other) < params.thresholds().lightFilter()) {
            return new Score(Double.NEGATIVE_INFINITY, t, false, true);
        }
        return new Score(head.harmLogit(embeddings.embedding(post), other), t, true, true);
    }
}
