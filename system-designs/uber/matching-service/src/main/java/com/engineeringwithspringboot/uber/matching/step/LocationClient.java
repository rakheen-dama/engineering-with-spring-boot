package com.engineeringwithspringboot.uber.matching.step;

import java.util.List;
import org.springframework.web.client.RestClient;

/** location-service: who is near? */
public class LocationClient {

    /** {@code region}: the part of the world the rider is in (episode 11 groups riders by it). */
    public record Found(String region, List<Candidate> drivers) {
    }

    private final RestClient http;

    public LocationClient(RestClient http) {
        this.http = http;
    }

    Found nearby(double lat, double lng, int radiusMetres, int limit) {
        return http.get().uri("/internal/drivers/nearby?lat={lat}&lng={lng}&radiusMetres={radius}&limit={limit}",
                lat, lng, radiusMetres, limit).retrieve().body(Found.class);
    }
}
