package com.engineeringwithspringboot.postgres.posts;

import com.engineeringwithspringboot.postgres.db.Query;
import org.springframework.stereotype.Component;

/**
 * Full-text search. The query is parsed and stemmed with the same 'english' configuration as the stored
 * {@code search} column, so "running", "runs" and "run" all become the lexeme {@code run}. The GIN index maps
 * lexemes to posts; {@code ts_rank} orders the matches by how often the words occur.
 */
@Component("tsvector-gin")
class TsvectorGin implements PostSearch {

    @Override
    public Query search(String text) {
        return Query.of("""
                SELECT id FROM posts, websearch_to_tsquery('english', ?) AS query
                WHERE search @@ query
                ORDER BY ts_rank(search, query) DESC, id
                LIMIT 20
                """, text);
    }
}
