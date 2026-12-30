package com.engineeringwithspringboot.showcase.uber.location.drivers;

import com.engineeringwithspringboot.showcase.uber.location.support.Refused.Code;
import com.engineeringwithspringboot.showcase.uber.location.web.Caller;
import com.engineeringwithspringboot.showcase.uber.location.web.MayAnswer;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** The drivers' phones. Whose position it is comes from the caller, never from the body. */
@RestController
class DutyController {

    private final Drivers drivers;

    DutyController(Drivers drivers) {
        this.drivers = drivers;
    }

    @Operation(operationId = "ping", summary = "Where the caller's car is")
    @PostMapping("/api/driver/position")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @MayAnswer({Code.INVALID_REQUEST, Code.POSITIONS_UNAVAILABLE})
    void ping(@Caller String driver, @Valid @RequestBody Ping ping) {
        drivers.ping(driver, ping);
    }

    @Operation(operationId = "offDuty", summary = "No search finds the caller any more, from now on")
    @PostMapping("/api/driver/off-duty")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @MayAnswer(Code.POSITIONS_UNAVAILABLE)
    void offDuty(@Caller String driver, @Valid @RequestBody OffDuty offDuty) {
        drivers.offDuty(driver, offDuty.session());
    }
}
