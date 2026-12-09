package com.engineeringwithspringboot.postgres.posts;

import com.engineeringwithspringboot.postgres.db.Query;
import org.springframework.stereotype.Component;

/**
 * ❌ A substring match. It knows letters, not words: "running" misses "runs" and "run", and "run" finds
 * "brunch", "prune" and "runway". No relevance either, so results come back in id order. And no B-tree can
 * serve a pattern with a leading %, so Postgres reads every row.
 */
@Component("ilike")
class Ilike implements PostSearch {

    @Override
    public Query search(String text) {
        return Query.of("SELECT id FROM posts WHERE content ILIKE '%' || ? || '%' ORDER BY id LIMIT 20", text);
    }
}
