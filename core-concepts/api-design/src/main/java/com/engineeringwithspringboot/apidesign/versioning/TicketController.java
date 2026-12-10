package com.engineeringwithspringboot.apidesign.versioning;

import com.engineeringwithspringboot.apidesign.catalog.Catalog;
import com.engineeringwithspringboot.apidesign.catalog.Ticket;
import com.engineeringwithspringboot.apidesign.errors.ApiException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/** {@code GET /tickets/{id}}, public. Which handler answers depends on {@code ?strategy=} and the API version. */
@RestController
class TicketController {

    private final Catalog catalog;

    TicketController(Catalog catalog) {
        this.catalog = catalog;
    }

    /** ❌ {@code in-place}: the team shipped the new shape at the same URL. Every client gets v2, ready or not. */
    @GetMapping(path = "/tickets/{id}", params = "strategy=in-place")
    TicketV2 inPlace(@PathVariable long id) {
        return v2(ticket(id));
    }

    /** {@code versioned}: clients that ask for nothing, or for 1, keep the shape they were written against. */
    @GetMapping(path = "/tickets/{id}", params = "strategy!=in-place", version = "1")
    TicketV1 versionOne(@PathVariable long id) {
        var t = ticket(id);
        return new TicketV1(t.id(), t.eventId(), t.section(), t.seat(), t.price(), t.available());
    }

    @GetMapping(path = "/tickets/{id}", params = "strategy!=in-place", version = "2")
    TicketV2 versionTwo(@PathVariable long id) {
        return v2(ticket(id));
    }

    private Ticket ticket(long id) {
        return catalog.ticket(id).orElseThrow(() -> ApiException.notFound("TICKET_NOT_FOUND", "No ticket with id " + id));
    }

    private static TicketV2 v2(Ticket t) {
        return new TicketV2(t.id(), t.eventId(), t.section(), t.seat(),
                new TicketV2.Money(t.price().toPlainString(), "ZAR"), t.available());
    }
}
