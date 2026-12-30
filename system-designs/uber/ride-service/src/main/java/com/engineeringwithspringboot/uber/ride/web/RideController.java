package com.engineeringwithspringboot.uber.ride.web;

import com.engineeringwithspringboot.uber.ride.domain.Fare;
import com.engineeringwithspringboot.uber.ride.domain.Fares;
import com.engineeringwithspringboot.uber.ride.domain.Offers;
import com.engineeringwithspringboot.uber.ride.domain.Place;
import com.engineeringwithspringboot.uber.ride.domain.Ride;
import com.engineeringwithspringboot.uber.ride.domain.Rides;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * The riders' and drivers' API. Who is calling is the {@code X-User-Id} header, trusted as it is (authentication is out
 * of scope); it is never taken from a body.
 */
@RestController
class RideController {

    static final String USER = "X-User-Id";

    record FareRequest(Place pickup, Place destination) {
    }

    record RideRequest(UUID fareId) {
    }

    enum Answer { ACCEPT, DECLINE }

    record OfferAnswer(UUID offerId, Answer answer) {
    }

    private final Fares fares;
    private final Rides rides;
    private final Offers offers;

    RideController(Fares fares, Rides rides, Offers offers) {
        this.fares = fares;
        this.rides = rides;
        this.offers = offers;
    }

    @PostMapping("/v1/fares")
    @ResponseStatus(HttpStatus.CREATED)
    Fare estimate(@RequestHeader(USER) String user, @RequestBody FareRequest request) {
        if (request.pickup() == null || request.destination() == null) {
            throw new IllegalArgumentException("pickup and destination are required");
        }
        return fares.estimate(user, request.pickup(), request.destination());
    }

    /** 201 for a new ride, 200 if this fare has been used for one already. */
    @PostMapping("/v1/rides")
    ResponseEntity<Ride> request(@RequestHeader(USER) String user, @RequestBody RideRequest request) {
        if (request.fareId() == null) {
            throw new IllegalArgumentException("fareId is required");
        }
        var requested = rides.request(user, request.fareId());
        return ResponseEntity.status(requested.created() ? HttpStatus.CREATED : HttpStatus.OK).body(requested.ride());
    }

    @GetMapping("/v1/rides/{rideId}")
    Ride get(@RequestHeader(USER) String user, @PathVariable UUID rideId) {
        return rides.get(rideId, user);
    }

    /** A driver's answer. 200 with where to go, 204 for a no, 409 if the ride isn't theirs to have any more. */
    @PatchMapping("/v1/rides/{rideId}")
    ResponseEntity<Ride> answer(@RequestHeader(USER) String user, @PathVariable UUID rideId,
                                @RequestBody OfferAnswer answer) {
        if (answer.offerId() == null || answer.answer() == null) {
            throw new IllegalArgumentException("offerId and answer are required");
        }
        if (answer.answer() == Answer.DECLINE) {
            offers.decline(rideId, answer.offerId(), user);
            return ResponseEntity.noContent().build();
        }
        offers.accept(rideId, answer.offerId(), user);
        return ResponseEntity.ok(rides.get(rideId, user));
    }

    @PostMapping("/v1/rides/{rideId}/cancel")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void cancel(@RequestHeader(USER) String user, @PathVariable UUID rideId) {
        rides.cancel(rideId, user);
    }

    @PostMapping("/v1/rides/{rideId}/pickup")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void pickUp(@RequestHeader(USER) String user, @PathVariable UUID rideId) {
        rides.pickUp(rideId, user);
    }

    @PostMapping("/v1/rides/{rideId}/complete")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void complete(@RequestHeader(USER) String user, @PathVariable UUID rideId) {
        rides.complete(rideId, user);
    }
}
