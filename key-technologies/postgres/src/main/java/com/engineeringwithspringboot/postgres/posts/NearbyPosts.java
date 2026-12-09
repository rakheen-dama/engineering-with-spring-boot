package com.engineeringwithspringboot.postgres.posts;

import com.engineeringwithspringboot.postgres.db.Query;

/** Episode 5: posts within a radius of a point. Returns {@code id}. */
public interface NearbyPosts {

    Query within(double lat, double lon, double meters);
}
