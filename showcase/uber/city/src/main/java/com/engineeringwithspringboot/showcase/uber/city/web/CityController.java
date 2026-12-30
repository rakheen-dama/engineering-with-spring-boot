package com.engineeringwithspringboot.showcase.uber.city.web;

import com.engineeringwithspringboot.showcase.uber.city.concert.Concerts;
import com.engineeringwithspringboot.showcase.uber.city.concert.Concerts.Standing;
import com.engineeringwithspringboot.showcase.uber.city.map.Place;
import com.engineeringwithspringboot.showcase.uber.city.people.Opening;
import com.engineeringwithspringboot.showcase.uber.city.people.People;
import com.engineeringwithspringboot.showcase.uber.city.people.Person;
import com.engineeringwithspringboot.showcase.uber.city.phone.Drivers;
import com.engineeringwithspringboot.showcase.uber.city.phone.Drivers.OnTheRoad;
import com.engineeringwithspringboot.showcase.uber.city.support.Partners;
import com.engineeringwithspringboot.showcase.uber.city.support.Refused;
import com.engineeringwithspringboot.showcase.uber.city.support.Refused.Code;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** The demo's buttons, and the switcher's list. That it is the dispatcher who presses them, the gateway sees to. */
@RestController
@RequestMapping("/api/city")
@ConditionalOnProperty("city.demo")
class CityController {

    record Everybody(List<Person> items) {
    }

    record Where(@NotNull(message = "is required") @DecimalMin(value = "-85.05112878", message = "must be a latitude up to 85.05112878")
                 @DecimalMax(value = "85.05112878", message = "must be a latitude up to 85.05112878") Double lat,
                 @NotNull(message = "is required") @DecimalMin(value = "-180", message = "must be a longitude up to 180")
                 @DecimalMax(value = "180", message = "must be a longitude up to 180") Double lng) {

        Place place() {
            return new Place(lat, lng);
        }
    }

    record SendDrivers(@NotNull(message = "is required") @Min(value = 1, message = "must be 1 to 200") @Max(value = 200, message = "must be 1 to 200") Integer count,
                       @NotNull(message = "is required") @Valid Where around,
                       @NotNull(message = "is required") @Min(value = 1, message = "must be 1 to 10000")
                       @Max(value = 10_000, message = "must be 1 to 10000") Integer radiusMetres,
                       @Min(value = 0, message = "must be 0 to 100") @Max(value = 100, message = "must be 0 to 100") Integer silentPercent,
                       @Min(value = 1, message = "must be 1 to 600") @Max(value = 600, message = "must be 1 to 600") Integer rideSeconds) {
    }

    record ConcertIsOver(@NotNull(message = "is required") @Min(value = 1, message = "must be 1 to 200") @Max(value = 200, message = "must be 1 to 200") Integer riders,
                         @NotNull(message = "is required") @Valid Where at) {
    }

    record Switch(@NotNull(message = "is required") Boolean answering) {
    }

    record PartnersNow(boolean maps, boolean push) {
    }

    record City(boolean ready, OnTheRoad drivers, Standing concert, PartnersNow partners) {
    }

    private final Opening opening;
    private final Drivers drivers;
    private final Concerts concerts;
    private final Partners partners;

    CityController(Opening opening, Drivers drivers, Concerts concerts, Partners partners) {
        this.opening = opening;
        this.drivers = drivers;
        this.concerts = concerts;
        this.partners = partners;
    }

    @Operation(operationId = "people", summary = "The switcher's list")
    @SecurityRequirements
    @GetMapping("/people")
    Everybody people() {
        return new Everybody(People.ALL);
    }

    @Operation(operationId = "city", summary = "How the city stands")
    @GetMapping
    City city() {
        return new City(opening.ready(), drivers.onTheRoad(), concerts.last(),
                new PartnersNow(partners.mapsAnswer(), partners.pushAnswers()));
    }

    @Operation(operationId = "sendDrivers", summary = "Put drivers on the road", description = "Answers when all are on duty, or after 4 s.")
    @MayAnswer({Code.INVALID_REQUEST, Code.BUSY})
    @PostMapping("/drivers")
    City sendDrivers(@Valid @RequestBody SendDrivers how) {
        onceOpen();
        drivers.send(how.count(), how.around().place(), how.radiusMetres(), Objects.requireNonNullElse(how.silentPercent(), 0),
                Duration.ofSeconds(Objects.requireNonNullElse(how.rideSeconds(), 20)));
        return city();
    }

    @Operation(operationId = "sendDriversHome", summary = "They go off duty; who is on a ride finishes it first")
    @DeleteMapping("/drivers")
    City sendDriversHome() {
        drivers.sendHome();
        return city();
    }

    @Operation(operationId = "concert", summary = "The concert is over: so many riders request at the same moment",
            description = "Answers at once; how it goes is in the city's standing.")
    @MayAnswer({Code.INVALID_REQUEST, Code.CONCERT_RUNNING, Code.BUSY})
    @PostMapping("/concert")
    @ResponseStatus(HttpStatus.ACCEPTED)
    City concert(@Valid @RequestBody ConcertIsOver concert) {
        onceOpen();
        concerts.isOver(concert.riders(), concert.at().place());
        return city();
    }

    @Operation(operationId = "switchPartner", summary = "Let the maps or the push provider refuse everything, or answer again")
    @MayAnswer({Code.INVALID_REQUEST, Code.NOT_FOUND})
    @PutMapping("/partners/{partner}")
    City switchPartner(@PathVariable String partner, @Valid @RequestBody Switch to) {
        switch (partner) {
            case "maps" -> partners.mapsAnswer(to.answering());
            case "push" -> partners.pushAnswers(to.answering());
            default -> throw new Refused(Code.NOT_FOUND);
        }
        return city();
    }

    /** Before that, a driver may still be finishing a ride of the city's last run. */
    private void onceOpen() {
        if (!opening.ready()) {
            throw new Refused(Code.BUSY);
        }
    }
}
