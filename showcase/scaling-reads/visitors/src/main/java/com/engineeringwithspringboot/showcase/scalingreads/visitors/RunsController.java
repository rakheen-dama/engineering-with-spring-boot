package com.engineeringwithspringboot.showcase.scalingreads.visitors;

import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Start a run, then read it until it is done. The app's UI reaches this through {@code /api/demo-visitors/runs}. */
@RestController
@RequestMapping("/runs")
class RunsController {

    private final Visitors visitors;

    RunsController(Visitors visitors) {
        this.visitors = visitors;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    Run.View start(@Valid @RequestBody NewRun body) {
        return visitors.start(body).view();
    }

    @GetMapping("/{id}")
    Run.View run(@PathVariable UUID id) {
        return visitors.run(id).view();
    }
}
