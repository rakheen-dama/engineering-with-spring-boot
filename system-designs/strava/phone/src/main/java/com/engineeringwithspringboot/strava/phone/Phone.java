package com.engineeringwithspringboot.strava.phone;

import com.engineeringwithspringboot.strava.phone.live.LiveSender;
import com.engineeringwithspringboot.strava.phone.recording.GpsPoint;
import com.engineeringwithspringboot.strava.phone.recording.Recorder;
import com.engineeringwithspringboot.strava.phone.recording.Recording;
import com.engineeringwithspringboot.strava.phone.recording.StateChange;
import com.engineeringwithspringboot.strava.phone.recording.StateChange.State;
import com.engineeringwithspringboot.strava.phone.sync.Network;
import com.engineeringwithspringboot.strava.phone.sync.Uploader;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * One athlete's phone with the app open. Buttons and GPS come in with the phone's own time; nothing here asks the
 * server for anything in order to go on.
 */
public final class Phone {

    private static final SecureRandom RANDOM = new SecureRandom();

    private final String athleteId;
    private final Recorder recorder;
    private final Uploader uploader;
    private final LiveSender live;
    private final Network network;
    private Recording current;
    private final List<Recording> finished = new CopyOnWriteArrayList<>();      // not saved on the server yet
    private final Object syncing = new Object();

    Phone(String athleteId, Recorder recorder, Uploader uploader, LiveSender live, Network network) {
        this.athleteId = athleteId;
        this.recorder = recorder;
        this.uploader = uploader;
        this.live = live;
        this.network = network;
    }

    public synchronized UUID start(String type, boolean share, Instant at) {
        if (current != null) {
            throw new IllegalStateException("already recording");
        }
        var recording = new Recording(newId(at), athleteId, type, share);
        recording.add(new StateChange(State.STARTED, at));
        recorder.started(recording);                         // if the phone can't store it, nothing has started
        current = recording;
        live.stateChanged(current);
        return current.id();
    }

    /** A GPS fix. Ignored while nothing is being recorded, or paused. */
    public synchronized void gps(GpsPoint point) {
        if (current != null && current.state() == State.STARTED) {
            current.add(point);
            recorder.point(current);
            live.point(current);
        }
    }

    public synchronized void pause(Instant at) {
        press(State.PAUSED, at);
    }

    public synchronized void resume(Instant at) {
        press(State.STARTED, at);
    }

    /** Ends the activity. It is saved by the next {@link #sync}. */
    public synchronized void stop(Instant at) {
        press(State.COMPLETE, at);
        if (current != null) {
            finished.add(current);
            current = null;
        }
    }

    private void press(State state, Instant at) {
        if (current != null) {
            current.add(new StateChange(state, at));
            recorder.stateChanged(current);
            live.stateChanged(current);
        }
    }

    /**
     * Tries to save every finished activity. Whether none is left. One sync at a time, but not under the phone's lock:
     * the next run can be recorded while the last one is still looking for a network.
     */
    public boolean sync() {
        synchronized (syncing) {
            for (var recording : finished) {
                if (uploader.upload(recording)) {
                    finished.remove(recording);
                }
            }
            return finished.isEmpty();
        }
    }

    /** The battery is empty: everything in memory is gone. */
    public synchronized void die() {
        current = null;
        finished.clear();
    }

    /** The app is opened again: it goes on with whatever the recorder can find. */
    public synchronized void reopen() {
        for (var recording : recorder.recover(athleteId)) {
            if (finished.stream().anyMatch(known -> known.id().equals(recording.id()))) {
                continue;
            }
            if (recording.finished()) {
                finished.add(recording);
            } else {
                current = recording;
            }
        }
    }

    /** What the athlete sees on the screen: from the phone's own copy. */
    public synchronized Optional<Recording> current() {
        return Optional.ofNullable(current);
    }

    public int unsaved() {
        return finished.size();
    }

    public void online(boolean online) {
        network.online(athleteId, online);
    }

    public boolean online() {
        return network.online(athleteId);
    }

    public long requests() {
        return network.requests(athleteId);
    }

    /** A UUIDv7: the start time in milliseconds, then random bits. */
    private static UUID newId(Instant at) {
        long high = (at.toEpochMilli() << 16) | 0x7000 | RANDOM.nextInt(1 << 12);
        long low = (RANDOM.nextLong() & 0x3FFF_FFFF_FFFF_FFFFL) | 0x8000_0000_0000_0000L;
        return new UUID(high, low);
    }
}
