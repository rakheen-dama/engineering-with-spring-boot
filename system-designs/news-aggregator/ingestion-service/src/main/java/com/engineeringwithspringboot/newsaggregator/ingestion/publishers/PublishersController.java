package com.engineeringwithspringboot.newsaggregator.ingestion.publishers;

import java.time.InstantSource;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** Operators register publishers here. Internal: the gateway doesn't route it. */
@RestController
class PublishersController {

    record Registration(String id, String name, String region, String feedUrl) {
    }

    private final Publishers publishers;
    private final InstantSource clock;

    PublishersController(Publishers publishers, InstantSource clock) {
        this.publishers = publishers;
        this.clock = clock;
    }

    /**
     * Registers a publisher. Every field is bounded (an id and a region are short codes, a name and a URL have a
     * length cap), so no article event built from them can approach Kafka's message size.
     */
    @PostMapping("/publishers")
    Publisher register(@RequestBody Registration registration) {
        if (registration.id() == null || !registration.id().matches("[a-z0-9][a-z0-9-]{0,62}")
                || registration.region() == null || !registration.region().matches("[A-Za-z0-9-]{1,16}")
                || registration.name() != null && registration.name().length() > 200
                || registration.feedUrl() == null || registration.feedUrl().length() > 2_048) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "id [a-z0-9-] up to 63, region [A-Za-z0-9-] up to 16, name up to 200, feedUrl up to 2,048");
        }
        return publishers.register(registration.id(), registration.name() == null ? registration.id()
                : registration.name(), registration.region(), registration.feedUrl(), clock.instant());
    }

    @GetMapping("/publishers")
    List<Publisher> all() {
        return publishers.all();
    }

    @GetMapping("/publishers/{id}")
    ResponseEntity<Publisher> one(@PathVariable String id) {
        return ResponseEntity.of(publishers.find(id));
    }
}
