package com.engineeringwithspringboot.cassandra.seats;

import static com.engineeringwithspringboot.cassandra.web.Strategies.pick;

import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/** Episode 6. 201 when this buyer now holds the seat, 409 when someone else does. */
@RestController
@RequestMapping("/events/{eventId}/seats/{seat}/hold")
class SeatController {

    record Hold(long buyer) {
    }

    private final Map<String, SeatHolds> strategies;

    SeatController(Map<String, SeatHolds> strategies) {
        this.strategies = strategies;
    }

    @PostMapping
    ResponseEntity<Void> hold(@PathVariable long eventId, @PathVariable String seat,
                              @RequestParam(defaultValue = "lwt") String strategy, @RequestBody Hold body) {
        return ResponseEntity.status(pick(strategies, strategy).hold(eventId, seat, body.buyer())
                ? HttpStatus.CREATED : HttpStatus.CONFLICT).build();
    }

    @GetMapping
    ResponseEntity<Long> holder(@PathVariable long eventId, @PathVariable String seat,
                                @RequestParam(defaultValue = "lwt") String strategy) {
        var holder = pick(strategies, strategy).holder(eventId, seat);
        return holder.isPresent() ? ResponseEntity.ok(holder.getAsLong()) : ResponseEntity.notFound().build();
    }
}
