package com.engineeringwithspringboot.apidesign.graphql;

import com.engineeringwithspringboot.apidesign.catalog.Event;
import com.engineeringwithspringboot.apidesign.catalog.Venue;
import java.util.concurrent.CompletableFuture;
import org.dataloader.DataLoader;
import org.springframework.stereotype.Component;

/**
 * Ask the DataLoader instead: it collects every venue id requested while GraphQL walks one level of the result,
 * then makes one call for all of them ({@link VenueLoader}). 100 events: 2 queries. {@code @BatchMapping} is
 * Spring's shorthand for exactly this.
 */
@Component("graphql-batched")
class BatchedVenue implements VenueResolver {

    @Override
    public CompletableFuture<Venue> venue(Event event, DataLoader<Long, Venue> venues) {
        return venues.load(event.venueId());
    }
}
