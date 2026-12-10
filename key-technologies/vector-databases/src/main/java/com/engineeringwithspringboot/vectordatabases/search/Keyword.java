package com.engineeringwithspringboot.vectordatabases.search;

import com.engineeringwithspringboot.vectordatabases.db.Query;
import org.springframework.stereotype.Component;

/**
 * ❌ Full-text search: an item matches when it contains the shopper's words (after stemming). "Kitten" never
 * matches "cat", so a shopper who doesn't use the catalogue's own words finds nothing.
 */
@Component("keyword")
class Keyword implements CatalogSearch {

    @Override
    public Query search(String text, int k) {
        return Query.of("""
                SELECT id, kind, code, name FROM catalog, websearch_to_tsquery('english', ?) query
                WHERE doc @@ query
                ORDER BY ts_rank_cd(doc, query) DESC, id
                LIMIT ?
                """, text, k);
    }
}
