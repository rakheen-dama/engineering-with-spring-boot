package com.engineeringwithspringboot.showcase.strava.activity.people;

import com.engineeringwithspringboot.showcase.strava.activity.support.InvalidInput;
import com.engineeringwithspringboot.showcase.strava.activity.web.Caller;
import com.engineeringwithspringboot.showcase.strava.activity.web.Problems;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.util.LinkedHashSet;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
class PeopleController {

    private static final int MOST_NAMES = 100;

    record Athletes(List<Athlete> items) {
    }

    record Introduction(
            @NotNull(message = "is required") String name,
            @NotNull(message = "is required") @Pattern(regexp = "[A-Z]{2}", message = "must be two capital letters") String country) {
    }

    private final People people;

    PeopleController(People people) {
        this.people = people;
    }

    @Operation(operationId = "people", summary = "The switcher's list", description = "Everybody, by name, at most 100")
    @Problems(401)
    @SecurityRequirements
    @GetMapping("/api/people")
    Athletes people() {
        return new Athletes(people.everybody());
    }

    @Operation(operationId = "athletes", summary = "Names by id", description = "Ids nobody has are left out; any order")
    @GetMapping("/api/athletes")
    Athletes athletes(@Caller Athlete me,
                      @Parameter(description = "separated by commas, at most 100: ada,ben") @RequestParam
                      @Pattern(regexp = "[a-z0-9-]+(,[a-z0-9-]+)*", message = "must be ids separated by commas") String ids) {
        var asked = new LinkedHashSet<>(List.of(ids.split(",")));
        if (asked.size() > MOST_NAMES) {
            throw new InvalidInput("ids", "must be at most 100");
        }
        return new Athletes(people.named(asked));
    }

    @Operation(operationId = "saveAthlete", summary = "Introduce oneself, or change one's name or country",
            description = "May be repeated. Activities saved before stay on the old country's board")
    @Problems({400, 403})
    @PutMapping("/api/athletes/{athleteId}")
    Athlete save(@Caller(writes = true) String me, @PathVariable String athleteId, @Valid @RequestBody Introduction introduction) {
        return people.save(me, introduction.name(), introduction.country());
    }
}
