package com.engineeringwithspringboot.vectordatabases.shape;

import com.engineeringwithspringboot.vectordatabases.db.Query;
import org.springframework.stereotype.Component;

/**
 * ❌ "Most similar first" reads naturally as similarity, descending. But an index scan can only produce rows in
 * ascending order of an operator the index knows ({@code <=>}), not of an expression over it. So Postgres computes the
 * expression for every row and sorts.
 */
@Component("similarity-desc")
class SimilarityDesc implements QueryShape {

    @Override
    public Query nearest(String vector, int k) {
        return Query.of("SELECT id FROM points ORDER BY 1 - (embedding <=> ?::vector) DESC LIMIT ?", vector, k);
    }
}
