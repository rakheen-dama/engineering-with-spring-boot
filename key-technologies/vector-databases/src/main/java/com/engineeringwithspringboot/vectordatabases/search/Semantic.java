package com.engineeringwithspringboot.vectordatabases.search;

import com.engineeringwithspringboot.vectordatabases.db.Query;
import com.engineeringwithspringboot.vectordatabases.db.Vectors;
import com.engineeringwithspringboot.vectordatabases.embed.MiniLm;
import org.springframework.stereotype.Component;

/**
 * Embed the shopper's text with the same model as the catalogue, then return the k items whose vectors are nearest:
 * {@code <=>} is pgvector's cosine distance. No index yet, so Postgres compares the query with every row (exact).
 */
@Component("semantic")
class Semantic implements CatalogSearch {

    private final MiniLm miniLm;

    Semantic(MiniLm miniLm) {
        this.miniLm = miniLm;
    }

    @Override
    public Query search(String text, int k) {
        return Query.of("""
                SELECT id, kind, code, name FROM catalog
                ORDER BY embedding <=> ?::vector
                LIMIT ?
                """, Vectors.literal(miniLm.embed(text)), k);
    }
}
