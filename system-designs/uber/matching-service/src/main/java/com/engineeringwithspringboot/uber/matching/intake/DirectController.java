package com.engineeringwithspringboot.uber.matching.intake;

import com.engineeringwithspringboot.uber.matching.RideRequest;
import com.engineeringwithspringboot.uber.matching.engine.Engine;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Episode 6's {@code direct} ❌ only: ride-service calls, instead of leaving the request in a queue. */
@RestController
class DirectController {

    private final Engine engine;

    DirectController(Engine engine) {
        this.engine = engine;
    }

    @PostMapping("/internal/matches")
    @ResponseStatus(HttpStatus.ACCEPTED)
    void match(@RequestBody RideRequest ride) {
        engine.start(ride);
    }
}
