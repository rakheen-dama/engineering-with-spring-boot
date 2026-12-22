package com.engineeringwithspringboot.showcase.strava.companions.outing;

import com.engineeringwithspringboot.showcase.strava.companions.CompanionsProperties;
import com.engineeringwithspringboot.showcase.strava.companions.people.People;
import com.engineeringwithspringboot.showcase.strava.companions.people.Person;
import com.engineeringwithspringboot.showcase.strava.companions.saving.Fellmark;
import com.engineeringwithspringboot.showcase.strava.companions.support.Refused;
import com.engineeringwithspringboot.showcase.strava.companions.support.Refused.Code;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.util.List;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Every companion's phone. */
@Component
class Phones {

    private final List<Phone> phones;

    Phones(Fellmark fellmark, CompanionsProperties properties) {
        try {
            Files.createDirectories(properties.journalDir());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        this.phones = People.ALL.stream().filter(Person::companion).map(person -> new Phone(person, fellmark, properties)).toList();
    }

    /** By name. */
    List<Phone> all() {
        return phones;
    }

    /** @throws Refused {@code not-found} if this isn't a companion */
    Phone of(String athleteId) {
        return phones.stream().filter(phone -> phone.person().id().equals(athleteId)).findFirst()
                .orElseThrow(() -> new Refused(Code.NOT_FOUND));
    }

    @Scheduled(fixedDelayString = "${companions.save-again-every}")
    void saveWhatWaits() {
        phones.forEach(Phone::saveSoon);
    }

    @PreDestroy
    void close() {
        phones.forEach(Phone::close);
    }
}
