package com.engineeringwithspringboot.showcase.uber.ride.rides;

import com.engineeringwithspringboot.showcase.uber.ride.rides.Offers.Found;
import com.engineeringwithspringboot.showcase.uber.ride.rides.Offers.Offer;
import com.engineeringwithspringboot.showcase.uber.ride.web.UserId;
import io.swagger.v3.oas.annotations.Hidden;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** What matching-service asks (contracts/openapi/internal-api.yaml). Every call may be repeated. */
@Hidden
@RestController
@RequestMapping("/internal")
class MatchingController {

    record Search(@NotNull(message = "is required") @Pattern(regexp = "85[0-9a-f]{6}fffffff", message = "must be a region") String region,
                  @NotNull(message = "is required") @Min(value = 0, message = "must be from 0 to 2")
                  @Max(value = 2, message = "must be from 0 to 2") Integer shard,
                  @NotNull(message = "is required") @Min(value = 1, message = "must be 1 or more") Integer regionsAsked,
                  @Min(value = 0, message = "must be 0 or more") Integer metres) {
    }

    record NewOffer(@NotNull(message = "is required") @UserId String driverId, @Valid Search search) {

        Found found() {
            return search == null ? Found.UNKNOWN : new Found(search.region(), search.shard(), search.regionsAsked(), search.metres());
        }
    }

    record Asked(@NotNull(message = "is required") @Size(max = 400, message = "must be at most 400")
                 List<@NotNull(message = "must be a person's id") @UserId String> driverIds) {
    }

    record Taken(List<String> taken) {
    }

    private final Offers offers;
    private final OverdueSearches searches;
    private final Drivers drivers;

    MatchingController(Offers offers, OverdueSearches searches, Drivers drivers) {
        this.offers = offers;
        this.searches = searches;
        this.drivers = drivers;
    }

    @PutMapping("/rides/{rideId}/offers/{offerId}")
    Offer offer(@PathVariable UUID rideId, @PathVariable UUID offerId, @Valid @RequestBody NewOffer offer) {
        return offers.make(rideId, offerId, offer.driverId(), offer.found());
    }

    @PostMapping("/rides/{rideId}/offers/{offerId}/withdraw")
    Offer withdraw(@PathVariable UUID rideId, @PathVariable UUID offerId) {
        return offers.withdraw(rideId, offerId);
    }

    @PostMapping("/rides/{rideId}/give-up")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void giveUp(@PathVariable UUID rideId) {
        searches.giveUp(rideId);
    }

    @PostMapping("/drivers/taken")
    Taken taken(@Valid @RequestBody Asked asked) {
        return new Taken(drivers.taken(asked.driverIds()));
    }
}
