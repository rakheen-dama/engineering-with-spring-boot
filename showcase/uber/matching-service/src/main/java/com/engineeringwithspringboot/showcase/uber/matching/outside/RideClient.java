package com.engineeringwithspringboot.showcase.uber.matching.outside;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.engineeringwithspringboot.showcase.uber.matching.MatchingProperties;
import com.engineeringwithspringboot.showcase.uber.matching.search.FoundBy;
import com.engineeringwithspringboot.showcase.uber.matching.search.OfferAnswer.Result;
import com.engineeringwithspringboot.showcase.uber.matching.search.OfferState;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/** ride-service: makes offers, and has the last word about them. Every call may be repeated. */
@Component
public class RideClient {

    /** Either the offer as it stands now, or why there is none. */
    public record Made(OfferState offer, Result refusal) {
    }

    record NewOffer(String driverId, FoundBy search) {
    }

    record DriverIds(List<String> driverIds) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Taken(Set<String> taken) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Problem(String code) {
    }

    private final Peer rides;

    RideClient(MatchingProperties properties, RestClient.Builder http) {
        this.rides = new Peer("ride-service", true, properties.ride(), http);
    }

    public Made offer(UUID rideId, UUID offerId, String driverId, FoundBy search) {
        return rides.ask(http -> new Made(http.put().uri("/internal/rides/{ride}/offers/{offer}", rideId, offerId)
                .contentType(MediaType.APPLICATION_JSON).body(new NewOffer(driverId, search)).retrieve().body(OfferState.class), null),
                refusal -> {
                    var why = why(refusal);
                    return why == null ? null : new Made(null, why);
                });
    }

    private static Result why(HttpClientErrorException refusal) {
        if (refusal.getStatusCode().isSameCodeAs(HttpStatus.NOT_FOUND)) {
            return Result.RIDE_CLOSED;
        }
        return !refusal.getStatusCode().isSameCodeAs(HttpStatus.CONFLICT) ? null : switch (code(refusal)) {
            case "ride-closed" -> Result.RIDE_CLOSED;
            case "offer-open" -> Result.OFFER_OPEN;
            case "too-late" -> Result.TOO_LATE;
            case "driver-busy" -> Result.DRIVER_BUSY;
            default -> null;
        };
    }

    private static String code(HttpClientErrorException refusal) {
        try {
            var problem = refusal.getResponseBodyAs(Problem.class);
            return problem == null || problem.code() == null ? "" : problem.code();
        } catch (RestClientException e) {
            return "";
        }
    }

    public OfferState withdraw(UUID rideId, UUID offerId) {
        return rides.ask(http -> http.post().uri("/internal/rides/{ride}/offers/{offer}/withdraw", rideId, offerId)
                .retrieve().body(OfferState.class));
    }

    public void giveUp(UUID rideId) {
        rides.ask(http -> http.post().uri("/internal/rides/{ride}/give-up", rideId).retrieve().toBodilessEntity());
    }

    /** Which of these can't be asked at this moment; 400 at most. */
    public Set<String> taken(List<String> driverIds) {
        return rides.ask(http -> http.post().uri("/internal/drivers/taken").contentType(MediaType.APPLICATION_JSON)
                .body(new DriverIds(driverIds)).retrieve().body(Taken.class)).taken();
    }
}
