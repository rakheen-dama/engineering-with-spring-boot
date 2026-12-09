package com.engineeringwithspringboot.postgres.profile;

import com.engineeringwithspringboot.postgres.db.Query;
import org.springframework.stereotype.Component;

/**
 * The same keys, plus {@code INCLUDE (id, title)}: every column the query returns is in the index, so it is
 * an Index Only Scan. Postgres skips the table for any page the visibility map marks all-visible (VACUUM
 * sets those bits). The price: a bigger index to keep up to date on every write.
 */
@Component("covering")
class Covering implements LatestPosts {

    @Override
    public Query latest(long userId) {
        return LatestPosts.against("profile_posts_covering", userId);
    }
}
