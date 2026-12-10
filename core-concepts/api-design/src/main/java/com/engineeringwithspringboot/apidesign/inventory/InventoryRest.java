package com.engineeringwithspringboot.apidesign.inventory;

import com.engineeringwithspringboot.apidesign.security.Caller;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** The inventory check as JSON over HTTP/1.1: {@code POST /internal/seats/check}. Our own services only. */
@RestController
class InventoryRest {

    record SeatCheck(long eventId, List<Long> ticketIds) {
    }

    record SeatStatus(long ticketId, boolean available) {
    }

    record SeatStatuses(List<SeatStatus> seats) {
    }

    private final Seats seats;

    InventoryRest(Seats seats) {
        this.seats = seats;
    }

    @PostMapping("/internal/seats/check")
    SeatStatuses check(@RequestBody SeatCheck check) {
        if (!Caller.current().is(Caller.SERVICE)) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        return new SeatStatuses(seats.check(check.eventId(), check.ticketIds()).entrySet().stream()
                .map(e -> new SeatStatus(e.getKey(), e.getValue())).toList());
    }
}
