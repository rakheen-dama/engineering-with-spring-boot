package com.engineeringwithspringboot.contention.web;

import com.engineeringwithspringboot.contention.BookingResult;
import com.engineeringwithspringboot.contention.BookingService;
import java.util.Map;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Counter-based strategies: naive, conditional-write, optimistic, queue, limit-*. */
@RestController
public class BookingController {

    public record BookingRequest(String userId) {
    }

    private final BookingService bookingService;

    public BookingController(BookingService bookingService) {
        this.bookingService = bookingService;
    }

    @PostMapping("/api/events/{eventId}/bookings")
    public ResponseEntity<Map<String, Object>> book(@PathVariable long eventId,
                                                    @RequestParam(defaultValue = "naive") String strategy,
                                                    @RequestBody BookingRequest request) {
        return toResponse(bookingService.book(strategy, eventId, request.userId()));
    }

    @GetMapping("/api/strategies")
    public Set<String> strategies() {
        return bookingService.availableStrategies();
    }

    static ResponseEntity<Map<String, Object>> toResponse(BookingResult result) {
        return switch (result) {
            case BookingResult.Booked(long bookingId) ->
                    ResponseEntity.status(HttpStatus.CREATED).body(Map.of("bookingId", bookingId));
            case BookingResult.SoldOut() ->
                    ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("error", "sold out"));
            case BookingResult.LimitReached() ->
                    ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("error", "ticket limit reached"));
        };
    }
}
