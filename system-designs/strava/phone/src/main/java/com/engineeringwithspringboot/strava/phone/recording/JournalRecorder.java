package com.engineeringwithspringboot.strava.phone.recording;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Episode 4's fix: memory, and a file on the phone that the new points are added to every few seconds. Writing each
 * point would keep the storage (and the battery) busy; every 10 seconds means that a phone that dies has lost at most
 * the last 10. Button presses are written at once: there are few, and each changes what the points mean.
 */
public class JournalRecorder implements Recorder {

    private static final Logger log = LoggerFactory.getLogger(JournalRecorder.class);

    private final Path directory;
    private final Duration interval;
    private final Map<UUID, Journal> open = new HashMap<>();

    public JournalRecorder(Path directory, Duration interval) {
        this.directory = directory;
        this.interval = interval;
        try {
            Files.createDirectories(directory);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Override
    public synchronized void started(Recording recording) {
        open.put(recording.id(), Journal.create(file(recording), recording));
    }

    @Override
    public synchronized void point(Recording recording) {
        var journal = open.get(recording.id());
        var point = recording.points().getLast();
        journal.add(point);
        if (Duration.between(journal.writtenUntil(), point.at()).compareTo(interval) >= 0) {
            journal.write(point.at());
        }
    }

    @Override
    public synchronized void stateChanged(Recording recording) {
        var journal = open.get(recording.id());
        var change = recording.states().getLast();
        journal.add(change);
        journal.write(change.at());
    }

    @Override
    public synchronized void synced(Recording recording) {
        open.remove(recording.id());
        try {
            Files.deleteIfExists(file(recording));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Also drops this process's open journals of the athlete: what was not written yet died with the phone. */
    @Override
    public synchronized List<Recording> recover(String athleteId) {
        var recordings = new ArrayList<Recording>();
        try (var files = Files.newDirectoryStream(directory, athleteId + "~*.journal")) {
            for (var file : files) {
                try {
                    Journal.read(file).ifPresent(recovered -> {
                        open.put(recovered.recording().id(), recovered.journal());
                        recordings.add(recovered.recording());
                    });
                } catch (RuntimeException e) {
                    // Not a torn last line but damage: put aside, so that it can't keep the app from opening.
                    log.warn("journal {} can't be read and is put aside", file, e);
                    Files.move(file, file.resolveSibling(file.getFileName() + ".damaged"));
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return recordings;
    }

    @Override
    public boolean keepsPoints() {
        return true;
    }

    private Path file(Recording recording) {
        return directory.resolve(recording.athleteId() + "~" + recording.id() + ".journal");
    }
}
