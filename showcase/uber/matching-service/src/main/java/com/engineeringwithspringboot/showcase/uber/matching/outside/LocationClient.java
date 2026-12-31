package com.engineeringwithspringboot.showcase.uber.matching.outside;

import com.engineeringwithspringboot.showcase.uber.matching.MatchingProperties;
import com.engineeringwithspringboot.showcase.uber.matching.search.Found;
import com.engineeringwithspringboot.showcase.uber.matching.search.RideRequest;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/** location-service: who is near? */
@Component
public class LocationClient {

    private final Peer location;

    LocationClient(MatchingProperties properties, RestClient.Builder http) {
        this.location = new Peer("location-service", true, properties.location(), http);
    }

    public Found nearby(RideRequest ride, int radiusMetres, int limit) {
        return location.ask(http -> http.get().uri("/internal/drivers/nearby?lat={lat}&lng={lng}&radiusMetres={radius}&limit={limit}",
                ride.lat(), ride.lng(), radiusMetres, limit).retrieve().body(Found.class));
    }
}
