package com.engineeringwithspringboot.showcase.contention.app.web;

import com.engineeringwithspringboot.showcase.contention.app.events.Events;
import com.engineeringwithspringboot.showcase.contention.app.events.Ledger;
import com.engineeringwithspringboot.showcase.contention.app.limits.CustomerLimit;
import com.engineeringwithspringboot.showcase.contention.app.orders.HoldRequest;
import com.engineeringwithspringboot.showcase.contention.app.orders.Order;
import com.engineeringwithspringboot.showcase.contention.app.orders.Orders;
import com.engineeringwithspringboot.showcase.contention.app.seats.SeatMap;
import com.engineeringwithspringboot.showcase.contention.app.support.Buyers;
import com.engineeringwithspringboot.showcase.contention.app.support.DatabaseClock;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/events")
class EventsController {

    /** @param standing tickets of the standing tier; 0 or absent: none */
    record NewEvent(@NotBlank @Size(max = 80) String name,
                    @Min(0) @Max(50) Integer rows,
                    @Min(0) @Max(60) Integer seatsPerRow,
                    @Min(0) @Max(100_000) Integer standing) {
    }

    /** What the buyer who is looking has of this event. @param holds checkouts in progress */
    record You(String buyer, int paid, int held, int limit, List<Order> holds) {
    }

    /** @param you null when nobody in particular is looking */
    record EventPage(Events.Event event, List<SeatMap.Place> seats, You you, Instant serverTime) {
    }

    private final Events events;
    private final SeatMap map;
    private final CustomerLimit limit;
    private final Orders orders;
    private final Ledger ledger;
    private final DatabaseClock clock;

    EventsController(Events events, SeatMap map, CustomerLimit limit, Orders orders, Ledger ledger,
                     DatabaseClock clock) {
        this.events = events;
        this.map = map;
        this.limit = limit;
        this.orders = orders;
        this.ledger = ledger;
        this.clock = clock;
    }

    @Operation(summary = "Create an event with rows of seats, a standing tier, or both")
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    Events.Event create(@Valid @RequestBody NewEvent body) {
        return events.create(body.name(), orZero(body.rows()), orZero(body.seatsPerRow()), orZero(body.standing()));
    }

    @Operation(summary = "The newest events, with what is left")
    @GetMapping
    List<Events.Event> list(@RequestParam(defaultValue = "50") @Min(1) @Max(200) int limit) {
        return events.list(limit);
    }

    @Operation(summary = "An event with its seat map, as this buyer sees it")
    @GetMapping("/{id}")
    EventPage event(@PathVariable long id,
                    @RequestParam(required = false) @Pattern(regexp = Buyers.PATTERN, message = Buyers.MESSAGE) String buyer) {
        var event = events.require(id);
        var now = clock.read();
        You you = null;
        if (buyer != null) {
            var count = limit.count(id, buyer, now);
            you = new You(buyer, count.paid(), count.held(), CustomerLimit.MAX, orders.open(id, buyer));
        }
        return new EventPage(event, map.of(id, buyer), you, now);
    }

    @Operation(summary = "Hold seats and standing tickets: all of it, or none",
            description = "409 seat-taken or sold-out, 422 limit-reached")
    @PostMapping("/{id}/holds")
    @ResponseStatus(HttpStatus.CREATED)
    Orders.Result hold(@PathVariable long id, @Valid @RequestBody HoldRequest body) {
        return orders.hold(id, body);
    }

    @Operation(summary = "The event's books, counted row by row, and whether they add up")
    @GetMapping("/{id}/stats")
    Ledger.Stats stats(@PathVariable long id,
                       @RequestParam(required = false) @Pattern(regexp = Buyers.PATTERN, message = Buyers.MESSAGE) String buyer) {
        return ledger.stats(id, buyer);
    }

    private static int orZero(Integer value) {
        return value == null ? 0 : value;
    }
}
