package com.engineeringwithspringboot.apidesign.graphql;

import com.engineeringwithspringboot.apidesign.catalog.Catalog;
import com.engineeringwithspringboot.apidesign.catalog.Event;
import com.engineeringwithspringboot.apidesign.catalog.Venue;
import java.util.concurrent.CompletableFuture;
import org.dataloader.DataLoader;
import org.springframework.stereotype.Component;

/** ❌ Look the venue up, one event at a time: 1 query for the events, then N for their venues. */
@Component("graphql-naive")
class NaiveVenue implements VenueResolver {

    private final Catalog catalog;

    NaiveVenue(Catalog catalog) {
        this.catalog = catalog;
    }

    @Override
    public CompletableFuture<Venue> venue(Event event, DataLoader<Long, Venue> venues) {
        return CompletableFuture.completedFuture(catalog.venue(event.venueId()));
    }
}
