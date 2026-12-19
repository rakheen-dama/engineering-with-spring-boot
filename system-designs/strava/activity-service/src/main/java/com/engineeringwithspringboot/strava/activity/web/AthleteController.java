package com.engineeringwithspringboot.strava.activity.web;

import static com.engineeringwithspringboot.strava.activity.web.ActivityController.require;

import com.engineeringwithspringboot.strava.activity.domain.Athletes;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Profiles and friendships: only what the other requirements need (managing friends is out of the source's scope). */
@RestController
class AthleteController {

    record Profile(String country) {
    }

    private final Athletes athletes;

    AthleteController(Athletes athletes) {
        this.athletes = athletes;
    }

    @PutMapping("/v1/athletes/{athleteId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void save(@RequestHeader(Caller.HEADER) String caller, @PathVariable String athleteId,
              @RequestBody Profile body) {
        Caller.requireSelf(caller, athleteId);
        require(athleteId.matches("[A-Za-z0-9_-]{1,64}"), "an athlete id is 1-64 letters, digits, - or _");
        require(body.country != null && body.country.matches("[A-Z]{2}"), "country must be two capital letters");
        athletes.save(athleteId, body.country);
    }

    /** The athlete accepts the friend. They are friends once the friend has accepted the athlete as well. */
    @PutMapping("/v1/friendships/{athleteId}/{friendId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void accept(@RequestHeader(Caller.HEADER) String caller, @PathVariable String athleteId,
                @PathVariable String friendId) {
        Caller.requireSelf(caller, athleteId);
        require(!athleteId.equals(friendId), "two different athletes");
        athletes.countryOf(athleteId);
        athletes.countryOf(friendId);
        athletes.accept(athleteId, friendId, true);
    }

    @DeleteMapping("/v1/friendships/{athleteId}/{friendId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void withdraw(@RequestHeader(Caller.HEADER) String caller, @PathVariable String athleteId,
                  @PathVariable String friendId) {
        Caller.requireSelf(caller, athleteId);
        athletes.accept(athleteId, friendId, false);
    }
}
