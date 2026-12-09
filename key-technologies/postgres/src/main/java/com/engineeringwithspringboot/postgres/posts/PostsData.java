package com.engineeringwithspringboot.postgres.posts;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Seeds the posts table once. Background post n (1..100,000) is generated from n, so the contracts can
 * compute what each query must return. Planted posts (1,000,001 and up) are the ones episodes 3 and 5
 * look for. Then VACUUM ANALYZE, so the planner knows the data.
 */
@Component
class PostsData implements ApplicationRunner {

    static final int POSTS = 100_000;
    static final double SF_LAT = 37.7749;
    static final double SF_LON = -122.4194;

    private final JdbcClient jdbc;

    PostsData(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (jdbc.sql("SELECT count(*) FROM posts").query(Long.class).single() > 0) return;

        // Eight words from a vocabulary with no "run" in it, anywhere in the world but the San Francisco area.
        // Every 10th post is a video, every 7th is tagged #coding.
        jdbc.sql("""
                WITH vocabulary(words) AS (SELECT ARRAY['coffee', 'garden', 'music', 'travel', 'sunset', 'recipe',
                        'kitten', 'puppy', 'beach', 'mountain', 'city', 'book', 'movie', 'concert', 'dinner', 'lunch',
                        'friends', 'family', 'weekend', 'holiday', 'ocean', 'river', 'forest', 'camera', 'guitar',
                        'piano', 'painting', 'yoga', 'cycling', 'swimming', 'hiking', 'coding', 'office', 'meeting',
                        'project', 'launch', 'design', 'football', 'pizza', 'tea'])
                INSERT INTO posts (id, user_id, content, metadata, lat, lon)
                SELECT n, 1 + n % 2000,
                       (SELECT string_agg(words[1 + abs(hashint8(n * 10 + k)) % array_length(words, 1)], ' ')
                        FROM generate_series(1, 8) AS k),
                       jsonb_build_object(
                           'type', CASE WHEN n % 10 = 0 THEN 'video' WHEN n % 10 < 4 THEN 'photo' ELSE 'text' END,
                           'hashtags', to_jsonb(array_remove(ARRAY[
                               CASE WHEN n % 7 = 0 THEN 'coding' END,
                               CASE WHEN n % 11 = 0 THEN 'food' END,
                               CASE WHEN n % 13 = 0 THEN 'travel' END], NULL))),
                       -60 + abs(hashint8(n)) % 120000 / 1000.0,
                       -- Keep generated posts at least 2 degrees of longitude away from San Francisco.
                       CASE WHEN abs((-180 + abs(hashint8(-n)) % 360000 / 1000.0) - :sfLon) < 2
                            THEN -180 + abs(hashint8(-n)) % 360000 / 1000.0 + 4
                            ELSE -180 + abs(hashint8(-n)) % 360000 / 1000.0 END
                FROM vocabulary, generate_series(1, :posts) AS n
                """).param("sfLon", SF_LON).param("posts", POSTS).update();

        // Episode 3: the forms of "run", and words that merely contain those letters. Posted at 0,0.
        jdbc.sql("""
                INSERT INTO posts (id, user_id, content, lat, lon) VALUES
                    (1000001, 1, 'Running shoes and running socks: my running checklist', 0, 0),
                    (1000002, 2, 'She runs before work every day', 0, 0),
                    (1000003, 3, 'Went for a run in the park', 0, 0),
                    (1000004, 4, 'Running late again', 0, 0),
                    (1000005, 5, 'Brunch with friends', 0, 0),
                    (1000006, 6, 'Time to prune the roses', 0, 0),
                    (1000007, 7, 'The runway show was great', 0, 0)
                """).update();

        // Episode 5: ten posts 0.2-2.2 km north-east of San Francisco's centre, ten posts 7.8-18 km away.
        jdbc.sql("""
                INSERT INTO posts (id, user_id, content, lat, lon)
                SELECT 1000100 + k, k, 'coffee with friends', :lat + k * 0.002, :lon + k * 0.002
                FROM generate_series(1, 10) AS k
                UNION ALL
                SELECT 1000110 + k, k, 'coffee with friends', :lat + 0.07 + k * 0.01, :lon
                FROM generate_series(1, 10) AS k
                """).param("lat", SF_LAT).param("lon", SF_LON).update();

        jdbc.sql("VACUUM ANALYZE posts").update();
    }
}
