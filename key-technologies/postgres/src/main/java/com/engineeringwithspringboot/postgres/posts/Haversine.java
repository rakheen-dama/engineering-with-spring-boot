package com.engineeringwithspringboot.postgres.posts;

import com.engineeringwithspringboot.postgres.db.Query;
import org.springframework.stereotype.Component;

/**
 * ❌ The great-circle distance, computed in SQL from the plain lat/lon columns. The maths is right; but the
 * condition is a formula over each row's values, so no index can narrow it down: Postgres computes it for
 * every post on Earth.
 */
@Component("haversine")
class Haversine implements NearbyPosts {

    @Override
    public Query within(double lat, double lon, double meters) {
        return Query.of("""
                SELECT id FROM posts
                WHERE 2 * 6371000 * asin(sqrt(
                          power(sin(radians(lat - ?) / 2), 2)
                        + cos(radians(?)) * cos(radians(lat)) * power(sin(radians(lon - ?) / 2), 2))) <= ?
                """, lat, lat, lon, meters);
    }
}
