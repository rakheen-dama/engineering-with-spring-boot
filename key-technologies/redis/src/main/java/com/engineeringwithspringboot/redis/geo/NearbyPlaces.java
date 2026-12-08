package com.engineeringwithspringboot.redis.geo;

import io.lettuce.core.GeoArgs;
import io.lettuce.core.GeoSearch;
import io.lettuce.core.api.sync.RedisCommands;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * Episode 7, the other sorted set. {@code GEOADD} stores each place in a sorted set, its score a geohash of
 * the coordinates, so nearby places sit next to each other in score order. {@code GEOSEARCH ... BYRADIUS}
 * reads the few geohash ranges that cover the circle, then drops the candidates outside the exact radius.
 */
@Component
public class NearbyPlaces {

    public static final String KEY = "places";

    private final RedisCommands<String, String> redis;

    NearbyPlaces(RedisCommands<String, String> redis) {
        this.redis = redis;
    }

    public void add(String name, double longitude, double latitude) {
        redis.geoadd(KEY, longitude, latitude, name);
    }

    public Set<String> within(double longitude, double latitude, double km) {
        return redis.geosearch(KEY, GeoSearch.fromCoordinates(longitude, latitude), GeoSearch.byRadius(km, GeoArgs.Unit.km));
    }
}
