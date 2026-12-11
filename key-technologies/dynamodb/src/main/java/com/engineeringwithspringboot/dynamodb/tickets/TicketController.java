package com.engineeringwithspringboot.dynamodb.tickets;

import static com.engineeringwithspringboot.dynamodb.web.Strategies.pick;

import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/ticket-events/{eventId}")
class TicketController {

    record Sale(boolean sold) {
    }

    private final Map<String, TicketSales> strategies;
    private final TicketEvents events;

    TicketController(Map<String, TicketSales> strategies, TicketEvents events) {
        this.strategies = strategies;
        this.events = events;
    }

    @PutMapping
    void open(@PathVariable String eventId, @RequestParam int seats) {
        if (seats < 0) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "seats can't be negative");
        if (!events.open(eventId, seats)) throw new ResponseStatusException(HttpStatus.CONFLICT, "event " + eventId + " is already open");
    }

    @PostMapping("/tickets")
    Sale buy(@PathVariable String eventId, @RequestParam String strategy, @RequestParam String buyer) {
        return new Sale(pick(strategies, strategy).buy(eventId, buyer));
    }

    @GetMapping
    TicketEvents.State state(@PathVariable String eventId) {
        return events.state(eventId);
    }
}
