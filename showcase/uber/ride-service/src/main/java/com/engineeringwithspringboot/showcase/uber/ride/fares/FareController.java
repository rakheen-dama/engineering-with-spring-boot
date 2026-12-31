package com.engineeringwithspringboot.showcase.uber.ride.fares;

import com.engineeringwithspringboot.showcase.uber.ride.people.Person;
import com.engineeringwithspringboot.showcase.uber.ride.support.Refused.Code;
import com.engineeringwithspringboot.showcase.uber.ride.web.Caller;
import com.engineeringwithspringboot.showcase.uber.ride.web.Caller.Who;
import com.engineeringwithspringboot.showcase.uber.ride.web.MayAnswer;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
class FareController {

    record Trip(@NotNull(message = "is required") @Valid Place pickup, @NotNull(message = "is required") @Valid Place destination) {
    }

    private final Fares fares;

    FareController(Fares fares) {
        this.fares = fares;
    }

    @Operation(operationId = "estimate", summary = "What a trip costs",
            description = "Fixed for 10 minutes. 503 `price-unavailable` when the maps don't answer, within 4 s.")
    @MayAnswer({Code.INVALID_REQUEST, Code.RIDERS_ONLY, Code.PRICE_UNAVAILABLE})
    @PostMapping("/api/fares")
    @ResponseStatus(HttpStatus.CREATED)
    Fare estimate(@Caller(Who.RIDER) Person me, @Valid @RequestBody Trip trip) {
        return fares.estimate(me.id(), trip.pickup(), trip.destination());
    }
}
