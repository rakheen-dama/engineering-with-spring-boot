package com.engineeringwithspringboot.showcase.instagram.follow.people;

import com.engineeringwithspringboot.showcase.instagram.follow.support.Refused.Code;
import com.engineeringwithspringboot.showcase.instagram.follow.web.Caller;
import com.engineeringwithspringboot.showcase.instagram.follow.web.MayAnswer;
import com.engineeringwithspringboot.showcase.instagram.follow.web.UserId;
import io.swagger.v3.oas.annotations.Operation;
import java.util.List;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/people")
class PeopleController {

    record Listed(List<Person> items) {
    }

    private final People people;

    PeopleController(People people) {
        this.people = people;
    }

    @Operation(operationId = "people", summary = "Whom to follow",
            description = "Everybody who is listed, by id, the caller too. No pages: it is the demo's list.")
    @MayAnswer({Code.PERSON_UNKNOWN, Code.BUSY, Code.DATABASE_UNAVAILABLE})
    @GetMapping
    Listed people(@Caller String me) {
        return new Listed(people.listed(me));
    }

    @Operation(operationId = "person", summary = "One person, with their counts")
    @MayAnswer({Code.INVALID_REQUEST, Code.PERSON_UNKNOWN, Code.NOT_FOUND, Code.BUSY, Code.DATABASE_UNAVAILABLE})
    @GetMapping("/{personId}")
    Person person(@Caller String me, @PathVariable @UserId String personId) {
        return people.person(me, personId);
    }

    @Operation(operationId = "follow", summary = "Follow them",
            description = "No body. Following somebody twice is following them once: 200. Oneself: 400. Nobody has this id: 404. "
                    + "Their posts are in the feed within seconds.")
    @MayAnswer({Code.INVALID_REQUEST, Code.PERSON_UNKNOWN, Code.NOT_FOUND, Code.BUSY, Code.DATABASE_UNAVAILABLE})
    @PutMapping("/{personId}/follow")
    Person follow(@Caller String me, @PathVariable @UserId String personId) {
        return people.follow(me, personId);
    }

    @Operation(operationId = "unfollow", summary = "Stop following them",
            description = "Somebody the caller doesn't follow: 200, nothing changes. From this answer on the page hides their posts by itself.")
    @MayAnswer({Code.INVALID_REQUEST, Code.PERSON_UNKNOWN, Code.NOT_FOUND, Code.BUSY, Code.DATABASE_UNAVAILABLE})
    @DeleteMapping("/{personId}/follow")
    Person unfollow(@Caller String me, @PathVariable @UserId String personId) {
        return people.unfollow(me, personId);
    }
}
