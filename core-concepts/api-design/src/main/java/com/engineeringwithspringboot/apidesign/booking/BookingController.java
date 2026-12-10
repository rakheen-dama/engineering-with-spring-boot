package com.engineeringwithspringboot.apidesign.booking;

import com.engineeringwithspringboot.apidesign.access.Policies;
import com.engineeringwithspringboot.apidesign.errors.ApiException;
import com.engineeringwithspringboot.apidesign.security.Caller;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.List;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Bookings are a sub-resource of events when created ({@code POST /events/{id}/bookings}) and a resource of
 * their own afterwards ({@code /bookings/{id}}). Every handler asks the access policy (episode 8).
 */
@RestController
class BookingController {

    private final Map<String, BookingIntake> intakes;
    private final Bookings bookings;
    private final Policies policies;

    BookingController(Map<String, BookingIntake> intakes, Bookings bookings, Policies policies) {
        this.intakes = intakes;
        this.bookings = bookings;
        this.policies = policies;
    }

    @PostMapping("/events/{eventId}/bookings")
    ResponseEntity<Booking> book(@PathVariable long eventId, @Valid @RequestBody BookingRequest request,
                                 @RequestParam(defaultValue = "idempotency-key") String strategy,
                                 @RequestHeader(name = "Idempotency-Key", required = false) String key,
                                 HttpServletRequest http) {
        var caller = Caller.current();
        if (!policies.of(http).mayBook(caller)) throw ApiException.forbidden();
        var intake = intakes.get(strategy);
        if (intake == null) throw ApiException.badRequest("UNKNOWN_STRATEGY", "Unknown strategy: " + strategy);
        return intake.book(caller.name(), eventId, request, key);
    }

    @GetMapping("/bookings/{id}")
    Booking booking(@PathVariable long id, HttpServletRequest http) {
        return visible(id, http);
    }

    @DeleteMapping("/bookings/{id}")
    ResponseEntity<Void> cancel(@PathVariable long id, HttpServletRequest http) {
        bookings.cancel(visible(id, http).id());
        return ResponseEntity.noContent().build();
    }

    /** The caller's own bookings; {@code ?user=} names someone else's, which only an admin may list. */
    @GetMapping("/bookings")
    List<Booking> list(@RequestParam(required = false) String user, HttpServletRequest http) {
        var caller = Caller.current();
        var whose = user == null ? caller.name() : user;
        if (!policies.of(http).mayList(caller, whose)) throw ApiException.forbidden();
        return bookings.of(whose);
    }

    /** Not yours looks exactly like not there: a 403 would confirm the booking exists. */
    private Booking visible(long id, HttpServletRequest http) {
        return bookings.find(id).filter(b -> policies.of(http).maySee(Caller.current(), b))
                .orElseThrow(() -> ApiException.notFound("BOOKING_NOT_FOUND", "No booking with id " + id));
    }
}
