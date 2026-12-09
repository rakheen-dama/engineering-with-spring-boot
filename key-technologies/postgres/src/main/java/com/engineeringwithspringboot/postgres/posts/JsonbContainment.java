package com.engineeringwithspringboot.postgres.posts;

import com.engineeringwithspringboot.postgres.db.Query;
import org.springframework.stereotype.Component;

/**
 * Ask whether the whole document contains a smaller one: {@code metadata @> {"type": "video", "hashtags":
 * ["coding"]}}. That is an operator the GIN index supports on the column itself.
 */
@Component("jsonb-containment")
class JsonbContainment implements TaggedVideos {

    @Override
    public Query videosTagged(String hashtag) {
        return Query.of("""
                SELECT id FROM posts
                WHERE metadata @> jsonb_build_object('type', 'video', 'hashtags', jsonb_build_array(?::text))
                """, hashtag);
    }
}
