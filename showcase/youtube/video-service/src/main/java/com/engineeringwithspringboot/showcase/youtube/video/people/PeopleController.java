package com.engineeringwithspringboot.showcase.youtube.video.people;

import com.engineeringwithspringboot.showcase.youtube.video.web.Problems;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
class PeopleController {

    record Everybody(List<Person> items) {
    }

    private final People people;

    PeopleController(People people) {
        this.people = people;
    }

    @Operation(operationId = "people", summary = "The switcher's list", description = "Makers first, then by name")
    @Problems(401)
    @SecurityRequirements
    @GetMapping("/api/people")
    Everybody people() {
        return new Everybody(people.all());
    }
}
