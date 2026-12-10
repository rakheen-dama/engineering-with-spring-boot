package com.engineeringwithspringboot.vectordatabases.dedup;

import com.engineeringwithspringboot.vectordatabases.db.Query;
import org.springframework.stereotype.Component;

/**
 * Take the k nearest first, in a MATERIALIZED CTE so the planner can't push the distance filter into the index scan,
 * then keep the ones close enough. The index walk stops after k rows. pgvector's 1.0 upgrade notes recommend exactly
 * this rewrite.
 */
@Component("materialized-cte")
class MaterializedCte implements NearDuplicates {

    @Override
    public Query within(String vector, double maxDistance, int k) {
        return Query.of("""
                WITH nearest AS MATERIALIZED (
                    SELECT id, embedding <=> ?::vector AS distance FROM points ORDER BY distance LIMIT ?
                )
                SELECT id FROM nearest WHERE distance < ? ORDER BY distance""", vector, k, maxDistance);
    }
}
