package com.engineeringwithspringboot.vectordatabases.hybrid;

import com.engineeringwithspringboot.vectordatabases.db.Query;
import com.engineeringwithspringboot.vectordatabases.db.Vectors;
import com.engineeringwithspringboot.vectordatabases.embed.MiniLm;
import com.engineeringwithspringboot.vectordatabases.search.CatalogSearch;
import org.springframework.stereotype.Component;

/**
 * Episode 6: run both searches and merge their rankings with Reciprocal Rank Fusion. Each list contributes
 * 1 / (60 + rank) to an item's score; an item near the top of either list rises, and one in both rises most. Ranks,
 * not raw scores, because a cosine distance and a {@code ts_rank_cd} are not on the same scale. 60 is the constant from
 * Cormack, Clarke and Büttcher (SIGIR 2009).
 * <p>
 * A model number like "KV-3817" means nothing to an embedding model, but full-text search matches it exactly; "a
 * planter for my succulents" matches no keyword, but its embedding is close to plant pots. Each list covers the other's
 * blind spot.
 */
@Component("hybrid-rrf")
class HybridRrf implements CatalogSearch {

    static final int CANDIDATES = 50;
    static final int RRF_K = 60;

    private final MiniLm miniLm;

    HybridRrf(MiniLm miniLm) {
        this.miniLm = miniLm;
    }

    @Override
    public Query search(String text, int k) {
        return Query.of("""
                WITH semantic AS (
                    SELECT id, row_number() OVER (ORDER BY distance) AS rank
                    FROM (SELECT id, embedding <=> ?::vector AS distance FROM catalog ORDER BY distance LIMIT ?) nearest
                ), keyword AS (
                    SELECT id, row_number() OVER (ORDER BY score DESC, id) AS rank
                    FROM (SELECT id, ts_rank_cd(doc, query) AS score
                          FROM catalog, websearch_to_tsquery('english', ?) query
                          WHERE doc @@ query ORDER BY score DESC, id LIMIT ?) matches
                ), fused AS (
                    SELECT id, sum(1.0 / (? + rank)) AS score
                    FROM (SELECT * FROM semantic UNION ALL SELECT * FROM keyword) ranked
                    GROUP BY id
                )
                SELECT c.id, c.kind, c.code, c.name FROM fused JOIN catalog c USING (id)
                ORDER BY fused.score DESC, c.id
                LIMIT ?
                """, Vectors.literal(miniLm.embed(text)), candidates(k), text, candidates(k), RRF_K, k);
    }

    /** Each list must hold at least k items, or a large k could not be filled. */
    static int candidates(int k) {
        return Math.max(CANDIDATES, k);
    }
}
