package com.engineeringwithspringboot.postgres.posts;

import com.engineeringwithspringboot.postgres.db.Query;
import org.springframework.stereotype.Component;

/**
 * ❌ Pull the fields out with {@code ->>} and {@code ->}, then compare. Right answer, but the GIN index on
 * {@code metadata} indexes the column, not these expressions, so Postgres reads every row.
 */
@Component("jsonb-arrow")
class JsonbArrow implements TaggedVideos {

    @Override
    public Query videosTagged(String hashtag) {
        return Query.of("""
                SELECT id FROM posts
                WHERE metadata ->> 'type' = 'video'
                  AND metadata -> 'hashtags' @> jsonb_build_array(?::text)
                """, hashtag);
    }
}
