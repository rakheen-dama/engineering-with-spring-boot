package com.engineeringwithspringboot.ml.harmfulcontent.serving;

import com.engineeringwithspringboot.ml.harmfulcontent.model.FeatureParams;
import com.engineeringwithspringboot.ml.harmfulcontent.model.LightModel;
import com.engineeringwithspringboot.ml.harmfulcontent.store.Post;
import org.springframework.stereotype.Component;

/**
 * ❌ Only the distilled linear model, at its own removal threshold. Cheap; but a line can't see "a money pitch *and*
 * a logo", and at 97.5% precision it removes a fraction of what the heavy model does.
 */
@Component("light-only")
class LightOnly implements Scoring {

    private final LightModel light;
    private final FeatureParams params;

    LightOnly(LightModel light, FeatureParams params) {
        this.light = light;
        this.params = params;
    }

    @Override
    public Score score(Post post, float[] other, RemovalThreshold threshold, EmbeddingSource embeddings) {
        return new Score(light.score(post.text(), post.image(), other), params.thresholds().lightSequence(), false,
                true);
    }
}
