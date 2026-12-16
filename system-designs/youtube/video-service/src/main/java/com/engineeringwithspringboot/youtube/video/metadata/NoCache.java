package com.engineeringwithspringboot.youtube.video.metadata;

import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** ❌ Every view reads Postgres: a hot video's reads all land on one row's database. */
@Component
@ConditionalOnProperty(name = "video.cache.mode", havingValue = "none")
class NoCache implements MetadataCache {

    @Override
    public Optional<Video> get(UUID id, Function<UUID, Optional<Video>> load) {
        return load.apply(id);
    }

    @Override
    public void changed(UUID id) {
    }
}
