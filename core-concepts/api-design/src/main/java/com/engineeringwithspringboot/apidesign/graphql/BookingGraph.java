package com.engineeringwithspringboot.apidesign.graphql;

import com.engineeringwithspringboot.apidesign.access.Policies;
import com.engineeringwithspringboot.apidesign.booking.Booking;
import com.engineeringwithspringboot.apidesign.booking.Bookings;
import com.engineeringwithspringboot.apidesign.catalog.Catalog;
import com.engineeringwithspringboot.apidesign.catalog.Event;
import com.engineeringwithspringboot.apidesign.security.Caller;
import org.springframework.graphql.data.method.annotation.Argument;
import org.springframework.graphql.data.method.annotation.ContextValue;
import org.springframework.graphql.data.method.annotation.QueryMapping;
import org.springframework.graphql.data.method.annotation.SchemaMapping;
import org.springframework.stereotype.Controller;

/**
 * Episode 8 on the GraphQL side. {@code /graphql} is one public endpoint, so authorization cannot live in the URL
 * rules: each resolver of something private asks the same access policy as the REST handler does.
 */
@Controller
class BookingGraph {

    private final Bookings bookings;
    private final Catalog catalog;
    private final Policies policies;

    BookingGraph(Bookings bookings, Catalog catalog, Policies policies) {
        this.bookings = bookings;
        this.catalog = catalog;
        this.policies = policies;
    }

    /** Null, as for a booking that does not exist, unless the policy lets this caller see it. */
    @QueryMapping
    Booking booking(@Argument long id, @ContextValue(name = "access", required = false) String access) {
        var caller = Caller.current();
        if (caller.anonymous()) return null;
        return bookings.find(id).filter(b -> policies.named(access).maySee(caller, b)).orElse(null);
    }

    @SchemaMapping
    Event event(Booking booking) {
        return catalog.event(booking.eventId());
    }
}
