package com.engineeringwithspringboot.postgres.profile;

import com.engineeringwithspringboot.postgres.db.Query;
import org.springframework.stereotype.Component;

/**
 * B-tree on {@code (user_id, created_at DESC)}. The index keeps one user's entries together, already in
 * the order the query wants: Postgres walks the first 20 entries and stops. No sort. It still visits the
 * table once per row (the title is not in the index).
 */
@Component("composite")
class Composite implements LatestPosts {

    @Override
    public Query latest(long userId) {
        return LatestPosts.against("profile_posts_composite", userId);
    }
}
