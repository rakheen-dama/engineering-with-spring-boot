package com.engineeringwithspringboot.postgres.profile;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Seeds episode 2's tables once, then VACUUM ANALYZE: fresh planner statistics and a set visibility map. */
@Component
class ProfileData implements ApplicationRunner {

    static final int USERS = 2_000;
    static final int POSTS = 200_000;
    static final int ACTIVE = 20_000;
    static final int MEMBERS = 100_000;

    private final JdbcClient jdbc;

    ProfileData(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (jdbc.sql("SELECT count(*) FROM profile_posts_no_index").query(Long.class).single() > 0) return;

        // Post n belongs to user 1 + n % 2000 and is n minutes newer than 2026-01-01, so each user's posts
        // are scattered over the whole table, one every 2,000 rows.
        jdbc.sql("""
                INSERT INTO profile_posts_no_index (id, user_id, title, created_at)
                SELECT n, 1 + n % :users, 'Post number ' || n, timestamptz '2026-01-01' + n * interval '1 minute'
                FROM generate_series(1, :posts) AS n
                """).param("users", USERS).param("posts", POSTS).update();
        jdbc.sql("INSERT INTO profile_posts_composite SELECT * FROM profile_posts_no_index").update();
        jdbc.sql("INSERT INTO profile_posts_covering SELECT * FROM profile_posts_no_index").update();

        // Members 1..80,000 have left (deleted). Members 80,001..100,000 are active, and the first 20,000
        // emails signed up again: member7@example.com is both deleted member 7 and active member 80,007.
        jdbc.sql("""
                INSERT INTO members (id, email, status)
                SELECT n, 'member' || CASE WHEN n > :members - :active THEN n - (:members - :active) ELSE n END
                              || '@example.com',
                       CASE WHEN n > :members - :active THEN 'active' ELSE 'deleted' END
                FROM generate_series(1, :members) AS n
                """).param("active", ACTIVE).param("members", MEMBERS).update();

        for (var table : new String[] {"profile_posts_no_index", "profile_posts_composite", "profile_posts_covering", "members"}) {
            jdbc.sql("VACUUM ANALYZE " + table).update();
        }
    }
}
