package com.engineeringwithspringboot.contention.web;

import com.engineeringwithspringboot.contention.BookingRepository;
import com.engineeringwithspringboot.contention.Event;
import com.engineeringwithspringboot.contention.EventNotFoundException;
import com.engineeringwithspringboot.contention.EventRepository;
import com.engineeringwithspringboot.contention.seats.SeatedEvents;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/events")
public class EventController {

    /**
     * Either {@code {"name": "...", "capacity": 100}} for a counter-only event, or
     * {@code {"name": "...", "rows": 10, "seatsPerRow": 20}} for an event with a seat map.
     */
    public record CreateEventRequest(String name, int capacity, Integer rows, Integer seatsPerRow) {
    }

    public record EventStats(long eventId, int capacity, int availableSeats, long bookings, long oversoldBy) {
    }

    private final EventRepository events;
    private final BookingRepository bookings;
    private final SeatedEvents seatedEvents;

    public EventController(EventRepository events, BookingRepository bookings, SeatedEvents seatedEvents) {
        this.events = events;
        this.bookings = bookings;
        this.seatedEvents = seatedEvents;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public EventStats create(@RequestBody CreateEventRequest request) {
        Event event = (request.rows() != null && request.seatsPerRow() != null)
                ? seatedEvents.create(request.name(), request.rows(), request.seatsPerRow())
                : events.save(new Event(request.name(), request.capacity()));
        return stats(event.getId());
    }

    /** The numbers to put on screen after a load test. */
    @GetMapping("/{eventId}/stats")
    public EventStats stats(@PathVariable long eventId) {
        var event = events.findById(eventId).orElseThrow(() -> new EventNotFoundException(eventId));
        long sold = bookings.countByEventId(eventId);
        return new EventStats(eventId, event.getCapacity(), event.getAvailableSeats(), sold,
                Math.max(0, sold - event.getCapacity()));
    }
}
