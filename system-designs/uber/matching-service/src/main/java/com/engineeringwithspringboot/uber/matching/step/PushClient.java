package com.engineeringwithspringboot.uber.matching.step;

import com.engineeringwithspringboot.uber.matching.RideRequest;
import java.time.Instant;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * The push provider (APNs, FCM). Best effort: two attempts, and a push that got lost looks like a driver who doesn't
 * answer. The source has a notification service for this one call; it has no data and nothing to scale, so it's here.
 */
public class PushClient {

    private static final Logger log = LoggerFactory.getLogger(PushClient.class);

    record Push(UUID offerId, UUID rideId, double lat, double lng, Instant expiresAt) {
    }

    private final RestClient http;

    public PushClient(RestClient http) {
        this.http = http;
    }

    void offer(String driverId, UUID offerId, RideRequest ride, Instant expiresAt) {
        for (int attempt = 1; attempt <= 2; attempt++) {
            try {
                http.post().uri("/push/{driver}", driverId)
                        .body(new Push(offerId, ride.rideId(), ride.lat(), ride.lng(), expiresAt))
                        .retrieve().toBodilessEntity();
                return;
            } catch (RestClientException e) {
                log.warn("offer {} could not be pushed (attempt {}): {}", offerId, attempt, e.toString());
            }
        }
    }
}
