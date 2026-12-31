package com.engineeringwithspringboot.showcase.uber.city.push;

import com.engineeringwithspringboot.showcase.uber.city.phone.Drivers;
import com.engineeringwithspringboot.showcase.uber.city.support.Partners;
import com.engineeringwithspringboot.showcase.uber.city.support.Refused;
import com.engineeringwithspringboot.showcase.uber.city.support.Refused.Code;
import com.engineeringwithspringboot.showcase.uber.city.web.UserId;
import io.swagger.v3.oas.annotations.Hidden;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** The push provider, as matching-service knows it: it takes a message, and doesn't say whether a phone was on. */
@Hidden
@RestController
class PushController {

    private final Partners partners;
    private final PushStreams streams;
    private final Drivers drivers;

    PushController(Partners partners, PushStreams streams, Drivers drivers) {
        this.partners = partners;
        this.streams = streams;
        this.drivers = drivers;
    }

    @PostMapping("/push/{driverId}")
    @ResponseStatus(HttpStatus.ACCEPTED)
    void push(@PathVariable @UserId String driverId, @Valid @RequestBody Push push) {
        if (!partners.pushAnswers()) {
            throw new Refused(Code.PUSH_REFUSED);
        }
        streams.send(driverId, push);
        drivers.look(driverId);
    }
}
