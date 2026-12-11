package com.engineeringwithspringboot.dynamodb.bookings;

import static com.engineeringwithspringboot.dynamodb.web.Strategies.pick;

import com.engineeringwithspringboot.dynamodb.bookings.BookingStore.Confirmation;
import com.engineeringwithspringboot.dynamodb.web.CostHeaders;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
class BookingController {

    record Result(String outcome, String code) {
    }

    private final Map<String, Bookings> strategies;
    private final BookingStore store;

    BookingController(Map<String, Bookings> strategies, BookingStore store) {
        this.strategies = strategies;
        this.store = store;
    }

    @PutMapping("/booking-events/{eventId}")
    void open(@PathVariable String eventId, @RequestParam int seats) {
        if (seats < 0) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "seats can't be negative");
        if (!store.open(eventId, seats)) throw new ResponseStatusException(HttpStatus.CONFLICT, "event " + eventId + " is already open");
    }

    @PostMapping("/booking-events/{eventId}/bookings")
    Result book(@PathVariable String eventId, @RequestParam String strategy, @RequestParam String buyer) {
        return switch (pick(strategies, strategy).book(eventId, buyer)) {
            case Bookings.Outcome.Booked booked -> new Result("booked", booked.code());
            case Bookings.Outcome.SoldOut soldOut -> new Result("sold-out", null);
            case Bookings.Outcome.AlreadyBooked again -> new Result("already-booked", null);
        };
    }

    /** The confirmation page: a strongly consistent GetItem, so a booking made a moment ago is there. */
    @GetMapping("/confirmations/{code}")
    ResponseEntity<Confirmation> confirmation(@PathVariable String code) {
        var read = store.confirmation(code, true);
        return read.value().isEmpty() ? ResponseEntity.notFound().build() : CostHeaders.read(read.map(c -> c.orElseThrow()));
    }
}
