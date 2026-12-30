package com.engineeringwithspringboot.uber.ride.web;

import com.engineeringwithspringboot.uber.ride.domain.Drivers;
import com.engineeringwithspringboot.uber.ride.domain.Offers;
import com.engineeringwithspringboot.uber.ride.domain.Rides;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** What matching-service may ask for. The gateway doesn't route it. Every call can be repeated. */
@RestController
class MatchingController {

    record NewOffer(String driverId, long windowMillis, Offers.Hold hold) {
    }

    private final Offers offers;
    private final Rides rides;
    private final Drivers drivers;

    MatchingController(Offers offers, Rides rides, Drivers drivers) {
        this.offers = offers;
        this.rides = rides;
        this.drivers = drivers;
    }

    /** 409 DRIVER_BUSY: try somebody else. 409 RIDE_CLOSED: stop looking. */
    @PutMapping("/internal/rides/{rideId}/offers/{offerId}")
    Offers.Offer offer(@PathVariable UUID rideId, @PathVariable UUID offerId, @RequestBody NewOffer offer) {
        return offers.make(rideId, offerId, offer.driverId(), Duration.ofMillis(offer.windowMillis()), offer.hold());
    }

    /** Episode 11: a batch leaves these out before it chooses. */
    @PostMapping("/internal/drivers/taken")
    List<String> taken(@RequestBody List<String> driverIds) {
        return drivers.taken(driverIds);
    }

    @GetMapping("/internal/offers/{offerId}")
    Offers.OfferState state(@PathVariable UUID offerId) {
        return offers.state(offerId);
    }

    @PostMapping("/internal/offers/{offerId}/release")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void release(@PathVariable UUID offerId) {
        offers.release(offerId);
    }

    @PostMapping("/internal/rides/{rideId}/give-up")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void giveUp(@PathVariable UUID rideId) {
        rides.giveUp(rideId);
    }

    @GetMapping("/internal/stats")
    Map<String, Long> stats() {
        return Map.of("offersRefused", offers.refused());
    }
}
