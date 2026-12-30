package com.engineeringwithspringboot.showcase.uber.ride.rides;

import com.engineeringwithspringboot.showcase.uber.ride.people.Person;
import com.engineeringwithspringboot.showcase.uber.ride.rides.Offers.Answer;
import com.engineeringwithspringboot.showcase.uber.ride.support.Refused.Code;
import com.engineeringwithspringboot.showcase.uber.ride.web.Caller;
import com.engineeringwithspringboot.showcase.uber.ride.web.Caller.Who;
import com.engineeringwithspringboot.showcase.uber.ride.web.MayAnswer;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/driver")
class DriverController {

    record OfferAnswer(@NotNull(message = "is required") Answer answer) {
    }

    private final DriverStates drivers;
    private final Offers offers;

    DriverController(DriverStates drivers, Offers offers) {
        this.drivers = drivers;
        this.offers = offers;
    }

    @Operation(operationId = "driverNow", summary = "How the caller stands: the open offer, the ride, the rest")
    @MayAnswer(Code.DRIVERS_ONLY)
    @GetMapping
    DriverNow now(@Caller(Who.DRIVER) Person me) {
        return drivers.now(me.id());
    }

    @Operation(operationId = "back", summary = "\"I'm back\": ends the rest after an offer nobody answered",
            description = "No body. Never ends an open offer.")
    @MayAnswer(Code.DRIVERS_ONLY)
    @PostMapping("/back")
    DriverNow back(@Caller(Who.DRIVER) Person me) {
        return drivers.back(me.id());
    }

    @Operation(operationId = "answerOffer", summary = "Yes or no to an offer", description = "ACCEPT: 200 with the ride, also when "
            + "said again; 409 `offer-over`, `ride-closed` or `driver-busy`. DECLINE: always 200. Any answer ends the rest, also one "
            + "that is too late.")
    @MayAnswer({Code.NOT_FOUND, Code.OFFER_OVER, Code.RIDE_CLOSED, Code.DRIVER_BUSY})
    @PutMapping("/offers/{offerId}")
    DriverNow answer(@Caller(Who.DRIVER) Person me, @PathVariable UUID offerId, @Valid @RequestBody OfferAnswer answer) {
        return offers.answer(me.id(), offerId, answer.answer());
    }
}
