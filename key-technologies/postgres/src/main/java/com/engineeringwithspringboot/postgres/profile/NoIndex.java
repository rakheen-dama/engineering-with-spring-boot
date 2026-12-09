package com.engineeringwithspringboot.postgres.profile;

import com.engineeringwithspringboot.postgres.db.Query;
import org.springframework.stereotype.Component;

/**
 * ❌ Only the primary key is indexed. To find one user's posts Postgres reads every page of the table
 * (Seq Scan), then sorts the 100 matches to keep 20. The work grows with the table, not with the answer.
 */
@Component("no-index")
class NoIndex implements LatestPosts {

    @Override
    public Query latest(long userId) {
        return LatestPosts.against("profile_posts_no_index", userId);
    }
}
