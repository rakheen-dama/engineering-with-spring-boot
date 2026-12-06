package com.engineeringwithspringboot.contention.web;

import com.engineeringwithspringboot.contention.UnknownStrategyException;
import com.engineeringwithspringboot.contention.holds.SeatHoldStrategy;
import com.engineeringwithspringboot.contention.seats.BlockBookingStrategy;
import com.engineeringwithspringboot.contention.seats.BlockResult;
import com.engineeringwithspringboot.contention.seats.SeatBookingStrategy;
import com.engineeringwithspringboot.contention.web.BookingController.BookingRequest;
import java.time.Duration;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Seat-level strategies: episodes 3 (one seat), 4 (adjacent block) and 7 (holds). */
@RestController
public class SeatController {

    private final Map<String, SeatBookingStrategy> seatStrategies;
    private final Map<String, BlockBookingStrategy> blockStrategies;
    private final Map<String, SeatHoldStrategy> holdStrategies;

    public SeatController(Map<String, SeatBookingStrategy> seatStrategies,
                          Map<String, BlockBookingStrategy> blockStrategies,
                          Map<String, SeatHoldStrategy> holdStrategies) {
        this.seatStrategies = Map.copyOf(seatStrategies);
        this.blockStrategies = Map.copyOf(blockStrategies);
        this.holdStrategies = Map.copyOf(holdStrategies);
    }

    @PostMapping("/api/events/{eventId}/seats/{seatLabel}/bookings")
    public ResponseEntity<Map<String, Object>> bookSeat(@PathVariable long eventId,
                                                        @PathVariable String seatLabel,
                                                        @RequestParam(defaultValue = "seat-conditional-write") String strategy,
                                                        @RequestBody BookingRequest request) {
        var result = UnknownStrategyException.lookup(seatStrategies, strategy).book(eventId, seatLabel, request.userId());
        return BookingController.toResponse(result);
    }

    @PostMapping("/api/events/{eventId}/blocks")
    public ResponseEntity<Map<String, Object>> bookBlock(@PathVariable long eventId,
                                                         @RequestParam(defaultValue = "pessimistic") String strategy,
                                                         @RequestParam(defaultValue = "4") int size,
                                                         @RequestBody BookingRequest request) {
        return switch (UnknownStrategyException.lookup(blockStrategies, strategy).bookBlock(eventId, size, request.userId())) {
            case BlockResult.Booked(var seats) -> ResponseEntity.status(HttpStatus.CREATED).body(Map.of("seats", seats));
            case BlockResult.NoBlockAvailable() ->
                    ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("error", "no adjacent block of " + size));
        };
    }

    @PostMapping("/api/seats/{seatId}/holds")
    public ResponseEntity<Map<String, Object>> hold(@PathVariable long seatId,
                                                    @RequestParam(defaultValue = "lease-db") String strategy,
                                                    @RequestParam(defaultValue = "600") long ttlSeconds,
                                                    @RequestBody BookingRequest request) {
        boolean held = UnknownStrategyException.lookup(holdStrategies, strategy)
                .hold(seatId, request.userId(), Duration.ofSeconds(ttlSeconds));
        return held
                ? ResponseEntity.status(HttpStatus.CREATED).body(Map.of("held", true))
                : ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("error", "seat is held or sold"));
    }

    @PostMapping("/api/seats/{seatId}/holds/confirm")
    public ResponseEntity<Map<String, Object>> confirm(@PathVariable long seatId,
                                                       @RequestParam(defaultValue = "lease-db") String strategy,
                                                       @RequestBody BookingRequest request) {
        boolean sold = UnknownStrategyException.lookup(holdStrategies, strategy).confirm(seatId, request.userId());
        return sold
                ? ResponseEntity.ok(Map.of("sold", true))
                : ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("error", "no live hold for this user"));
    }
}
