package com.engineeringwithspringboot.apidesign.fetching;

import com.engineeringwithspringboot.apidesign.errors.ApiException;
import com.engineeringwithspringboot.apidesign.catalog.Catalog;
import com.engineeringwithspringboot.apidesign.catalog.Venue;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Episode 2, the REST side. {@code GET /events/{id}} returns the fixed shape ({@link EventDetails}).
 * {@code ?fields=name,startsAt,lowestPrice&expand=venue} lets a client name the fields it wants and embed the
 * venue: REST can stop over- and under-fetching too, one parameter at a time.
 */
@RestController
class EventController {

    /** What {@code ?fields=} may name. Anything else is a client error. */
    static final Set<String> FIELDS = Set.of("id", "name", "description", "startsAt", "venueId", "lowestPrice", "tickets");

    private final Catalog catalog;

    EventController(Catalog catalog) {
        this.catalog = catalog;
    }

    @GetMapping("/events/{id}")
    Object event(@PathVariable long id, @RequestParam(required = false) List<String> fields,
                 @RequestParam(required = false) List<String> expand) {
        var event = catalog.event(id);
        if (fields == null && expand == null) {
            return new EventDetails(event.id(), event.name(), event.description(), event.startsAt(), event.venueId(),
                    catalog.tickets(id));
        }
        var wanted = fields == null ? List.of("id", "name", "startsAt", "venueId") : fields;
        var body = new LinkedHashMap<String, Object>();
        for (var field : wanted) {
            if (!FIELDS.contains(field)) throw ApiException.badRequest("UNKNOWN_FIELD", "Unknown field: " + field);
            body.put(field, switch (field) {
                case "id" -> event.id();
                case "name" -> event.name();
                case "description" -> event.description();
                case "startsAt" -> event.startsAt();
                case "venueId" -> event.venueId();
                case "lowestPrice" -> catalog.lowestPrice(id).orElse(null);
                case "tickets" -> catalog.tickets(id);
                default -> throw new IllegalStateException(field);
            });
        }
        if (expand != null && expand.contains("venue")) body.put("venue", venue(catalog.venue(event.venueId())));
        return body;
    }

    @GetMapping("/venues/{id}")
    Map<String, Object> venue(@PathVariable long id) {
        return venue(catalog.venue(id));
    }

    private static Map<String, Object> venue(Venue venue) {
        // The manager's username is not for the public.
        var body = new LinkedHashMap<String, Object>();
        body.put("id", venue.id());
        body.put("name", venue.name());
        body.put("city", venue.city());
        body.put("address", venue.address());
        return body;
    }
}
