package com.engineeringwithspringboot.apidesign.fetching;

import com.engineeringwithspringboot.apidesign.catalog.Ticket;
import java.time.OffsetDateTime;
import java.util.List;

/**
 * {@code GET /events/{id}} without {@code ?fields=}: one fixed shape, built for the web page's seat map, so it
 * carries every seat. A client that needs four fields still downloads all of it.
 */
public record EventDetails(long id, String name, String description, OffsetDateTime startsAt, long venueId,
                           List<Ticket> tickets) {
}
