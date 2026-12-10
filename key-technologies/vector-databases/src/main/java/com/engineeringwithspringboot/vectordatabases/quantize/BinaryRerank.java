package com.engineeringwithspringboot.vectordatabases.quantize;

import com.engineeringwithspringboot.vectordatabases.db.Query;
import org.springframework.stereotype.Component;

/**
 * Two-stage retrieval: the small bit index proposes 10 x k candidates, then the full vectors of just those candidates
 * re-rank them by cosine distance. The index that has to stay in memory is the small one; the full vectors are read
 * for a hundred rows, not a hundred thousand. The same shape as a recommender's cheap candidate generation followed by
 * an expensive ranker.
 */
@Component("binary-rerank")
class BinaryRerank implements CompactSearch {

    static final int OVERSAMPLE = 10;

    @Override
    public Query nearest(String vector, int k) {
        return Query.of("""
                SELECT id FROM (
                    SELECT id, embedding FROM points
                    ORDER BY binary_quantize(embedding)::bit(384) <~> binary_quantize(?::vector)
                    LIMIT ?
                ) candidates
                ORDER BY embedding <=> ?::vector
                LIMIT ?""", vector, OVERSAMPLE * k, vector, k);
    }
}
