package com.engineeringwithspringboot.elasticsearch.geo;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.elasticsearch.ElasticsearchIntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.List;
import java.util.Map;

@ElasticsearchIntegrationTest
public abstract class NearbySearchContractTest {

    // Times Square. One degree of latitude is ~111.32 km; one degree of longitude here is ~84.3 km.
    static final double LAT = 40.7580, LON = -73.9855;
    static final double KM_LAT = 1 / 111.32, KM_LON = 1 / (111.32 * Math.cos(Math.toRadians(LAT)));

    @Autowired Map<String, NearbySearch> strategies;

    protected abstract String strategy();

    NearbySearch search() {
        return strategies.get(strategy());
    }

    @BeforeEach
    void restaurants() throws Exception {
        search().createIndex();
        search().addAll(List.of(
                new Restaurant("here", "Right here", LAT, LON),
                new Restaurant("north", "1.5 km north", LAT + 1.5 * KM_LAT, LON),
                new Restaurant("corner", "1.8 km north and 1.8 km east: 2.5 km away", LAT + 1.8 * KM_LAT, LON + 1.8 * KM_LON),
                new Restaurant("far", "10 km south", LAT - 10 * KM_LAT, LON)));
    }

    @Test
    void onlyRestaurantsInsideTheRadiusMatch() throws Exception {
        assertThat(search().within(LAT, LON, 2))
                .as("restaurants within 2 km")
                .containsExactlyInAnyOrder("here", "north");
    }
}
