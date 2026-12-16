package com.engineeringwithspringboot.ml.harmfulcontent.serving;

import com.engineeringwithspringboot.ml.harmfulcontent.store.Post;

/** Episode 11: which models a score request runs. Beans named by their key (?scoring=). */
public interface Scoring {

    /**
     * @param value     the score compared with {@code threshold} (a harm logit, or the light model's estimate of one;
     *                  negative infinity when the cascade's filter stopped the request)
     * @param heavy     the heavy model ran
     * @param light     the light model ran
     */
    record Score(double value, double threshold, boolean heavy, boolean light) {

        public boolean remove() {
            return value >= threshold;
        }
    }

    Score score(Post post, float[] other, RemovalThreshold threshold, EmbeddingSource embeddings);
}
