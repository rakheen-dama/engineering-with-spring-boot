package com.engineeringwithspringboot.showcase.strava.companions.outing;

import com.engineeringwithspringboot.showcase.strava.companions.CompanionsProperties;
import com.engineeringwithspringboot.showcase.strava.companions.live.LiveSender;
import com.engineeringwithspringboot.showcase.strava.companions.people.Course;
import com.engineeringwithspringboot.showcase.strava.companions.people.Person;
import com.engineeringwithspringboot.showcase.strava.companions.recording.ActivityIds;
import com.engineeringwithspringboot.showcase.strava.companions.recording.Journal;
import com.engineeringwithspringboot.showcase.strava.companions.recording.Point;
import com.engineeringwithspringboot.showcase.strava.companions.recording.Recording;
import com.engineeringwithspringboot.showcase.strava.companions.saving.Fellmark;
import com.engineeringwithspringboot.showcase.strava.companions.saving.Upload;
import com.engineeringwithspringboot.showcase.strava.companions.support.Refused;
import com.engineeringwithspringboot.showcase.strava.companions.support.Refused.Code;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.locks.ReentrantLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * One companion's phone: it records an outing in real time, shares it live, and saves it like any phone. Recording never waits
 * for the network, and a finished recording stays here until the server has all of it.
 */
final class Phone {

    private static final Logger log = LoggerFactory.getLogger(Phone.class);

    record Outing(UUID activityId, Instant startedAt, Instant endsAt, int distanceMeters, int points) {
    }

    private record Out(Journal journal, LiveSender live, Instant endsAt) {
    }

    private record Finished(Journal journal, LiveSender live, Upload upload) {
    }

    private final Person person;
    private final Fellmark fellmark;
    private final CompanionsProperties properties;
    private final List<Finished> waiting = new ArrayList<>();       // finished, and not known to be on the server
    private final ReentrantLock saving = new ReentrantLock();       // one at a time; recording doesn't need it
    private int refused;
    private Out out;

    /** Finds what was still on the phone. An outing that was cut short ends with the last entry of its journal. */
    Phone(Person person, Fellmark fellmark, CompanionsProperties properties) {
        this.person = person;
        this.fellmark = fellmark;
        this.properties = properties;
        for (var journal : Journal.found(properties.journalDir(), properties.journalEvery(), person.id())) {
            if (journal.isRefused()) {
                refused++;
                continue;
            }
            journal.finish(Instant.EPOCH);
            waiting.add(finished(journal, new LiveSender(fellmark, journal.recording(), properties.liveEvery())));
        }
    }

    Person person() {
        return person;
    }

    /** @throws Refused {@code already-out} */
    synchronized void sendOut(Duration length) {
        if (out != null) {
            throw new Refused(Code.ALREADY_OUT);
        }
        var start = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        var recording = new Recording(ActivityIds.newAt(start.toEpochMilli()), person.id(), person.sport(), true, start);
        var journal = Journal.start(properties.journalDir(), properties.journalEvery(), recording);
        var live = new LiveSender(fellmark, recording, properties.liveEvery()).start();
        var outing = new Out(journal, live, start.plus(length));
        out = outing;
        var way = new Course(person.country(), person.sport(), start.toEpochMilli()).points(start, length);
        Thread.ofPlatform().daemon().name("outing-" + person.id()).start(() -> move(outing, way));
    }

    private void move(Out outing, List<Point> way) {
        for (var point : way) {
            if (!waitUntil(outing, point.at())) {
                return;
            }
            synchronized (this) {
                if (out != outing) {
                    return;
                }
                if (outing.journal.position(point)) {
                    outing.live.changed();
                }
            }
        }
        finish(outing, outing.endsAt);
    }

    /** False once the outing is over: called back, or the app is being closed. */
    private synchronized boolean waitUntil(Out outing, long at) {
        try {
            for (long left = at - System.currentTimeMillis(); out == outing && left > 0; left = at - System.currentTimeMillis()) {
                wait(left);
            }
            return out == outing;
        } catch (InterruptedException e) {
            return false;
        }
    }

    void callBack() {
        Out outing;
        synchronized (this) {
            outing = out;
        }
        if (outing != null) {
            finish(outing, Instant.now());
        }
    }

    private void finish(Out outing, Instant at) {
        synchronized (this) {
            if (out != outing) {
                return;                                             // somebody else has
            }
            outing.journal.finish(at);
            outing.live.changed();
            waiting.add(finished(outing.journal, outing.live));
            out = null;
            notifyAll();
        }
        saveSoon();
    }

    private Finished finished(Journal journal, LiveSender live) {
        return new Finished(journal, live, Upload.of(fellmark, journal.recording(), properties.chunkPoints()));
    }

    void saveSoon() {
        synchronized (this) {
            if (waiting.isEmpty()) {
                return;
            }
        }
        Thread.ofPlatform().daemon().name("saving-" + person.id()).start(this::save);
    }

    /** Tries every recording that waits, unless somebody is at it already. */
    void save() {
        if (!saving.tryLock()) {
            return;
        }
        try {
            List<Finished> now;
            synchronized (this) {
                now = List.copyOf(waiting);
            }
            now.forEach(this::save);
        } finally {
            saving.unlock();
        }
    }

    private void save(Finished one) {
        switch (one.upload.go()) {
            case SAVED -> {
                one.journal.forget();
                done(one, 0);
                one.live.makeSureTheEndIsKnown();
            }
            case REFUSED -> {
                one.journal.refused(one.upload.refusal());
                done(one, 1);
                log.warn("an activity of {} was refused ({}) and stays on the phone", person.id(), one.upload.refusal());
            }
            case LATER -> { }
        }
    }

    private synchronized void done(Finished one, int refusals) {
        waiting.remove(one);
        refused += refusals;
    }

    /** Null at home. */
    synchronized Outing outing() {
        if (out == null) {
            return null;
        }
        var recording = out.journal.recording();
        return new Outing(recording.id(), recording.states().getFirst().at(), out.endsAt, recording.distanceMeters(), recording.size());
    }

    /** Finished activities that are on this phone only, refused ones too. */
    synchronized int unsaved() {
        return waiting.size() + refused;
    }

    /** The app is closed. What was recorded is in the journal; the next start goes on from there. */
    synchronized void close() {
        if (out != null) {
            out.live.close();
            out.journal.flush();
            out = null;
            notifyAll();
        }
    }
}
