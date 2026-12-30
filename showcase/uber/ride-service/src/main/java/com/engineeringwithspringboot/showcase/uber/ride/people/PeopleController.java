package com.engineeringwithspringboot.showcase.uber.ride.people;

import com.engineeringwithspringboot.showcase.uber.ride.support.Refused.Code;
import com.engineeringwithspringboot.showcase.uber.ride.web.Caller;
import com.engineeringwithspringboot.showcase.uber.ride.web.MayAnswer;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/me")
class PeopleController {

    record Introduction(@NotNull(message = "is required") String name, String car, String plate) {
    }

    private final People people;

    PeopleController(People people) {
        this.people = people;
    }

    @Operation(operationId = "me", summary = "Who the caller is")
    @MayAnswer(Code.PERSON_UNKNOWN)
    @GetMapping
    Person me(@Caller Person me) {
        return me;
    }

    @Operation(operationId = "introduce", summary = "Introduce oneself, or change one's name or car",
            description = "The one call that somebody unknown may make. With a car and a plate: a driver; without: a rider. "
                    + "A driver doesn't become a rider later, nor the other way round: 400.")
    @MayAnswer(Code.INVALID_REQUEST)
    @PutMapping
    Person introduce(@Caller String me, @Valid @RequestBody Introduction introduction) {
        return people.introduce(me, introduction.name(), introduction.car(), introduction.plate());
    }
}
