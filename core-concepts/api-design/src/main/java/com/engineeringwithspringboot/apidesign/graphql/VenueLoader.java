package com.engineeringwithspringboot.apidesign.graphql;

import com.engineeringwithspringboot.apidesign.catalog.Catalog;
import com.engineeringwithspringboot.apidesign.catalog.Venue;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.context.annotation.Configuration;
import org.springframework.graphql.execution.BatchLoaderRegistry;
import reactor.core.publisher.Mono;

/** The batch behind {@link BatchedVenue}: every requested venue id in one {@code WHERE id = ANY(?)}. */
@Configuration
class VenueLoader {

    VenueLoader(BatchLoaderRegistry registry, Catalog catalog) {
        registry.forTypePair(Long.class, Venue.class).registerMappedBatchLoader((ids, env) ->
                Mono.fromSupplier(() -> catalog.venues(ids).stream()
                        .collect(Collectors.toMap(Venue::id, Function.identity()))));
    }
}
