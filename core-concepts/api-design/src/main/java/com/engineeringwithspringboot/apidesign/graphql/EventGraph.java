package com.engineeringwithspringboot.apidesign.graphql;

import com.engineeringwithspringboot.apidesign.errors.ApiException;
import com.engineeringwithspringboot.apidesign.catalog.Catalog;
import com.engineeringwithspringboot.apidesign.catalog.Event;
import com.engineeringwithspringboot.apidesign.catalog.Ticket;
import com.engineeringwithspringboot.apidesign.catalog.Venue;
import com.engineeringwithspringboot.apidesign.pagination.PageRequest;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import org.dataloader.DataLoader;
import org.springframework.graphql.data.method.annotation.Argument;
import org.springframework.graphql.data.method.annotation.ContextValue;
import org.springframework.graphql.data.method.annotation.QueryMapping;
import org.springframework.graphql.data.method.annotation.SchemaMapping;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Controller;

/** Resolvers for events: one method per field that is not a plain property of {@link Event}. */
@Controller
class EventGraph {

    private final Catalog catalog;
    private final JdbcClient jdbc;
    private final Map<String, VenueResolver> venueResolvers;

    EventGraph(Catalog catalog, JdbcClient jdbc, Map<String, VenueResolver> venueResolvers) {
        this.catalog = catalog;
        this.jdbc = jdbc;
        this.venueResolvers = venueResolvers;
    }

    @QueryMapping
    Event event(@Argument long id) {
        return catalog.event(id);
    }

    @QueryMapping
    List<Event> events(@Argument Integer first) {
        int limit = first == null || first < 1 ? PageRequest.DEFAULT_LIMIT : Math.min(first, PageRequest.MAX_LIMIT);
        return jdbc.sql("""
                SELECT id, venue_id, name, description, starts_at, created_at FROM events
                ORDER BY created_at DESC, id DESC LIMIT ?
                """).param(limit).query(Event.class).list();
    }

    @SchemaMapping
    CompletableFuture<Venue> venue(Event event, DataLoader<Long, Venue> venues,
                                   @ContextValue(name = "strategy") String strategy) {
        var resolver = venueResolvers.get(strategy);
        if (resolver == null) throw ApiException.badRequest("UNKNOWN_STRATEGY", "Unknown strategy: " + strategy);
        return resolver.venue(event, venues);
    }

    @SchemaMapping
    BigDecimal lowestPrice(Event event) {
        return catalog.lowestPrice(event.id()).orElse(null);
    }

    @SchemaMapping
    List<Ticket> tickets(Event event) {
        return catalog.tickets(event.id());
    }
}
