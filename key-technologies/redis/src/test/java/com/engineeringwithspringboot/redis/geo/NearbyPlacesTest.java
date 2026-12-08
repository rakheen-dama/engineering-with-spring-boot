package com.engineeringwithspringboot.redis.geo;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.redis.RedisIntegrationTest;
import io.lettuce.core.api.sync.RedisCommands;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

@RedisIntegrationTest
class NearbyPlacesTest {

    @Autowired NearbyPlaces places;
    @Autowired RedisCommands<String, String> redis;

    @Test
    void findsPlacesWithinTheExactRadius() {
        redis.flushall();
        places.add("waterfront", 18.4197, -33.9036);     // ~2.4 km from the city centre
        places.add("table-mountain", 18.4039, -33.9628); // ~4.6 km
        places.add("kirstenbosch", 18.4325, -33.9875);   // ~7 km: near enough to be a candidate, outside 5 km
        places.add("cape-point", 18.4975, -34.3568);     // ~48 km

        assertThat(places.within(18.4241, -33.9249, 5)).containsExactlyInAnyOrder("waterfront", "table-mountain");
        assertThat(redis.type(NearbyPlaces.KEY)).as("a geo index is a sorted set").isEqualTo("zset");
    }
}
