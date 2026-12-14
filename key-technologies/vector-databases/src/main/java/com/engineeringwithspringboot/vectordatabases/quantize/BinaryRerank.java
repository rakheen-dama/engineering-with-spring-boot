package com.engineeringwithspringboot.vectordatabases.quantize;

import com.engineeringwithspringboot.vectordatabases.db.Query;
import org.springframework.stereotype.Component;

/**
 * Two-stage retrieval: the small bit index proposes 10 x k candidates, then the full vectors of just those candidates
 * re-rank them by cosine distance. The index that has to stay in memory is the small one; the full vectors are read
 * for a hundred rows, not a hundred thousand. The same shape as a recommender's cheap candidate generation followed by
 * an expensive ranker.
 *
 * <p>The candidate search gets a beam ({@code hnsw.ef_search}) of twice the candidates it asks for. With the default
 * of 40 for 100 candidates, Hamming distance's many ties strand whole queries in the wrong cluster: over 18 builds of
 * the bit index, 0-8 of the 100 queries found none of their true neighbours and mean recall fell below 0.95 in 4 builds
 * (0.917-0.998). A beam of 100 left at most one stranded query (0.988-0.998); 200, none (0.998 in all 18).
 */
@Component("binary-rerank")
class BinaryRerank implements CompactSearch {

    static final int OVERSAMPLE = 10;
    static final int BEAM_PER_CANDIDATE = 2;

    @Override
    public Query nearest(String vector, int k) {
        return Query.of("""
                SELECT id FROM (
                    SELECT id, embedding FROM points
                    ORDER BY binary_quantize(embedding)::bit(384) <~> binary_quantize(?::vector)
                    LIMIT ?
                ) candidates
                ORDER BY embedding <=> ?::vector
                LIMIT ?""", vector, OVERSAMPLE * k, vector, k)
                .with("hnsw.ef_search", Integer.toString(BEAM_PER_CANDIDATE * OVERSAMPLE * k));
    }
}
