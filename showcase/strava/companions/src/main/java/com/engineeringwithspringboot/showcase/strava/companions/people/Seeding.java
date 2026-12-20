package com.engineeringwithspringboot.showcase.strava.companions.people;

import com.engineeringwithspringboot.showcase.strava.companions.CompanionsProperties;
import com.engineeringwithspringboot.showcase.strava.companions.saving.Answer;
import com.engineeringwithspringboot.showcase.strava.companions.saving.Answer.Then;
import com.engineeringwithspringboot.showcase.strava.companions.saving.Fellmark;
import com.engineeringwithspringboot.showcase.strava.companions.saving.Upload;
import jakarta.annotation.PreDestroy;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.http.HttpMethod;
import org.springframework.stereotype.Component;

/**
 * Introduces the people to Fellmark and to each other, once, and gives them their last ten days, at every start
 * (contracts/README.md, "The people"). Everything goes through the public API and may be interrupted anywhere: the next round,
 * or the next start, goes on where this one stopped.
 */
@Component
public class Seeding {

    private static final Logger log = LoggerFactory.getLogger(Seeding.class);

    private final Fellmark fellmark;
    private final CompanionsProperties properties;
    private final Thread thread = Thread.ofPlatform().daemon().name("seeding").unstarted(this::untilDone);
    private final Set<UUID> saved = new HashSet<>();
    private volatile boolean done;

    Seeding(Fellmark fellmark, CompanionsProperties properties) {
        this.fellmark = fellmark;
        this.properties = properties;
    }

    /** People, friendships and history are there. */
    public boolean done() {
        return done;
    }

    @EventListener(ApplicationReadyEvent.class)
    void start() {
        thread.start();
    }

    @PreDestroy
    void stop() throws InterruptedException {
        thread.interrupt();
        thread.join(2_000);
    }

    private void untilDone() {
        var today = LocalDate.now(ZoneOffset.UTC);
        try {
            var said = new Said(properties.journalDir());
            while (!introduced(said) || !active(today)) {
                Thread.sleep(properties.saveAgainEvery());
            }
            done = true;
            log.info("the people, their friendships and {} activities are there", saved.size());
        } catch (InterruptedException e) {
            // closed: the next start goes on
        } catch (RuntimeException e) {
            log.error("the people can't be introduced", e);
        }
    }

    private boolean introduced(Said said) {
        if (!said.nothing()) {
            var known = known();
            if (known == Known.CANT_TELL) {
                return false;
            }
            if (known == Known.NO) {
                log.info("Fellmark has never heard of the people any more: they are introduced again");
                said.startAnew();
                saved.clear();
            }
        }
        for (var person : People.ALL) {
            if (!tell(said, "athlete " + person.id(), person.id(), "/api/athletes/" + person.id(),
                    Map.of("name", person.name(), "country", person.country()))) {
                return false;
            }
        }
        for (var yes : People.YESES) {
            if (!tell(said, "yes " + yes.from() + " " + yes.about(), yes.from(), "/api/friends/" + yes.about(), null)) {
                return false;
            }
        }
        return true;
    }

    private boolean tell(Said said, String what, String who, String path, Object body) {
        if (said.contains(what)) {
            return true;
        }
        var answer = fellmark.askPatiently(who, HttpMethod.PUT, path, body);
        if (answer.then() == Then.GO_ON) {
            said.add(what);
            return true;
        }
        refuse(answer, what);
        return false;
    }

    private enum Known { YES, NO, CANT_TELL }

    /** The first who was introduced: a database that was made anew has forgotten them all. */
    private Known known() {
        var first = People.ALL.getFirst().id();
        var answer = fellmark.ask(first, HttpMethod.GET, "/api/athletes?ids=" + first, null);
        if (answer.code().equals("person-unknown")) {
            return Known.NO;
        }
        return answer.then() == Then.GO_ON ? Known.YES : Known.CANT_TELL;
    }

    private boolean active(LocalDate today) {
        for (var person : People.ALL) {
            for (int back = properties.historyDays(); back > 0; back--) {
                var recording = History.of(person, today.minusDays(back)).orElse(null);
                if (recording == null || saved.contains(recording.id())) {
                    continue;
                }
                var upload = Upload.askingFirst(fellmark, recording, properties.chunkPoints());
                switch (upload.go()) {
                    case SAVED -> saved.add(recording.id());
                    case LATER -> {
                        return false;
                    }
                    case REFUSED -> throw new IllegalStateException("an activity of " + person.id() + " was refused: " + upload.refusal());
                }
            }
        }
        return true;
    }

    private static void refuse(Answer answer, String what) {
        if (answer.then() == Then.STOP) {
            throw new IllegalStateException("\"" + what + "\" was refused: " + answer.status() + " " + answer.code());
        }
    }
}
