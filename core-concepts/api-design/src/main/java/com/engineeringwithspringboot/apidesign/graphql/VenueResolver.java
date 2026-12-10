package com.engineeringwithspringboot.apidesign.graphql;

import com.engineeringwithspringboot.apidesign.catalog.Event;
import com.engineeringwithspringboot.apidesign.catalog.Venue;
import java.util.concurrent.CompletableFuture;
import org.dataloader.DataLoader;

/**
 * Episode 3: how {@code Event.venue} is resolved. GraphQL calls this once per event in the result, so a list of
 * 100 events calls it 100 times. Beans are named by {@code ?strategy=}.
 */
public interface VenueResolver {

    CompletableFuture<Venue> venue(Event event, DataLoader<Long, Venue> venues);
}
