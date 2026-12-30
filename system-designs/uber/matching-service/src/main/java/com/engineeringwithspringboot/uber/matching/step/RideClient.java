package com.engineeringwithspringboot.uber.matching.step;

import java.time.Instant;
import java.util.Collection;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

/** ride-service: makes offers, and has the last word about them. Every call can be repeated. */
public class RideClient {

    /** How ride-service keeps the driver for this offer; NONE when a lock here does it (episode 5). */
    public enum Hold { NONE, STATUS, LEASE }

    record Offer(UUID offerId, Instant expiresAt) {
    }

    /** {@code outcome}: null while the driver is thinking. */
    record OfferState(String outcome) {
    }

    /** What the refusal says: DRIVER_BUSY or RIDE_CLOSED. */
    static class OfferRefused extends RuntimeException {

        final String reason;

        OfferRefused(String reason) {
            super(reason);
            this.reason = reason;
        }
    }

    private final RestClient http;

    public RideClient(RestClient http) {
        this.http = http;
    }

    Offer offer(UUID rideId, UUID offerId, String driverId, long windowMillis, Hold hold) {
        try {
            return http.put().uri("/internal/rides/{ride}/offers/{offer}", rideId, offerId)
                    .body(Map.of("driverId", driverId, "windowMillis", windowMillis, "hold", hold))
                    .retrieve().body(Offer.class);
        } catch (HttpClientErrorException e) {
            if (e.getStatusCode() == HttpStatus.CONFLICT) {
                throw new OfferRefused(String.valueOf(e.getResponseBodyAs(Map.class).get("reason")));
            }
            throw e;
        }
    }

    Set<String> taken(Collection<String> driverIds) {
        return Set.of(http.post().uri("/internal/drivers/taken").contentType(MediaType.APPLICATION_JSON).body(driverIds)
                .retrieve().body(String[].class));
    }

    String outcome(UUID offerId) {
        return http.get().uri("/internal/offers/{offer}", offerId).retrieve().body(OfferState.class).outcome();
    }

    public void release(UUID offerId) {
        http.post().uri("/internal/offers/{offer}/release", offerId).retrieve().toBodilessEntity();
    }

    void giveUp(UUID rideId) {
        http.post().uri("/internal/rides/{ride}/give-up", rideId).retrieve().toBodilessEntity();
    }
}
