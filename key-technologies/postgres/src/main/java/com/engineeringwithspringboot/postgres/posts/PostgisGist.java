package com.engineeringwithspringboot.postgres.posts;

import com.engineeringwithspringboot.postgres.db.Query;
import org.springframework.stereotype.Component;

/**
 * PostGIS: {@code ST_DWithin} on the {@code geography} column, in metres. It first asks the GiST index for
 * points whose bounding box is near the circle's, then checks the exact distance on that handful.
 */
@Component("postgis-gist")
class PostgisGist implements NearbyPosts {

    @Override
    public Query within(double lat, double lon, double meters) {
        return Query.of("""
                SELECT id FROM posts
                WHERE ST_DWithin(location, ST_SetSRID(ST_MakePoint(?, ?), 4326)::geography, ?)
                """, lon, lat, meters);
    }
}
