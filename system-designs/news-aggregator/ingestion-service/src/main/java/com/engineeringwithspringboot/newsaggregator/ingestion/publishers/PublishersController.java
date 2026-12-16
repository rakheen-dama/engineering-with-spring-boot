package com.engineeringwithspringboot.newsaggregator.ingestion.publishers;

import java.time.InstantSource;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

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

    @PostMapping("/publishers")
    Publisher register(@RequestBody Registration registration) {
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
