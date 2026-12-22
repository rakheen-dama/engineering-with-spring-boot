package com.engineeringwithspringboot.showcase.strava.companions.outing;

import com.engineeringwithspringboot.showcase.strava.companions.people.Seeding;
import com.engineeringwithspringboot.showcase.strava.companions.recording.Type;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** The other athletes, and sending them out (contracts/openapi, "The companions"). */
@RestController
@RequestMapping("/api/companions")
class CompanionsController {

    record Athlete(String athleteId, String name, String country) {
    }

    record Companion(Athlete athlete, Type type, Phone.Outing outing, int unsaved) {

        static Companion of(Phone phone) {
            var person = phone.person();
            return new Companion(new Athlete(person.id(), person.name(), person.country()), person.sport(), phone.outing(),
                    phone.unsaved());
        }
    }

    record Companions(boolean seeded, List<Companion> items) {
    }

    record SendOut(@NotNull(message = "is required") @Min(value = 1, message = "must be 1 to 60")
                   @Max(value = 60, message = "must be 1 to 60") Integer minutes) {
    }

    private final Phones phones;
    private final Seeding seeding;

    CompanionsController(Phones phones, Seeding seeding) {
        this.phones = phones;
        this.seeding = seeding;
    }

    @Operation(summary = "The other athletes, and what their phones are doing")
    @GetMapping
    Companions all() {
        return new Companions(seeding.done(), phones.all().stream().map(Companion::of).toList());
    }

    @Operation(summary = "Send a companion out, sharing live")
    @PostMapping("/{athleteId}/outing")
    @ResponseStatus(HttpStatus.CREATED)
    Companion sendOut(@PathVariable String athleteId, @Valid @RequestBody SendOut request) {
        var phone = phones.of(athleteId);
        phone.sendOut(Duration.ofMinutes(request.minutes()));
        return Companion.of(phone);
    }

    @Operation(summary = "Enough: finish now, and save")
    @DeleteMapping("/{athleteId}/outing")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void callBack(@PathVariable String athleteId) {
        phones.of(athleteId).callBack();
    }
}
