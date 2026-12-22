package com.engineeringwithspringboot.showcase.strava.companions.recording;

import com.engineeringwithspringboot.showcase.strava.companions.recording.StateChange.State;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * A recording and its file, so that a phone that dies has lost the last few seconds at most. A line per thing that happened:
 * <pre>
 * A 01a23067-... dunja RUN true   the activity
 * S STARTED 1796108400000         a button
 * P -33.918861 18.4233 1796...    a point
 * R not-yours                     the server has refused it for good
 * </pre>
 * Buttons are written at once, points with the first one that comes {@code every} after the last write. A write counts once the
 * storage has it. One that breaks off leaves a line without its end: reading stops before it, and the next write goes there.
 */
public final class Journal {

    private static final Logger log = LoggerFactory.getLogger(Journal.class);
    private static final String SUFFIX = ".journal";

    private final Path file;
    private final long every;
    private final Recording recording;
    private final StringBuilder pending = new StringBuilder();
    private long length;                  // of what is written and whole
    private long written;                 // the time of the last entry written
    private String refusal;

    private Journal(Path file, Duration every, Recording recording) {
        this.file = file;
        this.every = every.toMillis();
        this.recording = recording;
    }

    /** @throws UncheckedIOException if the phone can't store the start: then nothing has started */
    public static Journal start(Path directory, Duration every, Recording recording) {
        var journal = new Journal(directory.resolve(recording.athleteId() + "~" + recording.id() + SUFFIX), every, recording);
        journal.pending.append("A ").append(recording.id()).append(' ').append(recording.athleteId()).append(' ')
                .append(recording.type()).append(' ').append(recording.shared()).append('\n');
        journal.add(recording.states().getLast());
        try {
            journal.write();
        } catch (IOException e) {
            throw new UncheckedIOException("the start can't be stored", e);
        }
        return journal;
    }

    /** What this athlete's phone still has, in the order it was recorded. A file that makes no sense is put aside. */
    public static List<Journal> found(Path directory, Duration every, String athleteId) {
        var found = new ArrayList<Journal>();
        try (var files = Files.newDirectoryStream(directory, athleteId + "~*" + SUFFIX)) {
            for (var file : files) {
                try {
                    found.add(read(file, every));
                } catch (IOException | RuntimeException e) {
                    putAside(file, e);
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        found.sort((one, other) -> one.recording.states().getFirst().at().compareTo(other.recording.states().getFirst().at()));
        return found;
    }

    /** Whether the position was taken. */
    public synchronized boolean position(Point point) {
        if (!recording.take(point)) {
            return false;
        }
        add(point);
        if (point.at() - written >= every) {
            tryToWrite();
        }
        return true;
    }

    /** At {@code at}, or with the last entry if that was later. */
    public synchronized void finish(Instant at) {
        if (recording.press(State.COMPLETE, at)) {
            add(recording.states().getLast());
            tryToWrite();
        }
    }

    /** The server won't have it, whatever the phone does: the copy stays, and is never sent again. */
    public synchronized void refused(String code) {
        refusal = code;
        pending.append("R ").append(code).append('\n');
        tryToWrite();
    }

    /** The server has all of it. */
    public synchronized void forget() {
        pending.setLength(0);
        try {
            Files.deleteIfExists(file);
        } catch (IOException e) {
            log.warn("a saved recording can't be removed from the phone: it will be saved once more, which changes nothing", e);
        }
    }

    /** Whatever is still waiting in memory: the app is being closed. */
    public synchronized void flush() {
        if (!pending.isEmpty()) {
            tryToWrite();
        }
    }

    public Recording recording() {
        return recording;
    }

    public synchronized boolean isRefused() {
        return refusal != null;
    }

    private void add(Point point) {
        pending.append("P ").append(point.lat()).append(' ').append(point.lon()).append(' ').append(point.at()).append('\n');
    }

    private void add(StateChange change) {
        pending.append("S ").append(change.state()).append(' ').append(change.at().toEpochMilli()).append('\n');
    }

    /** The recording goes on in memory without its storage; the next write brings what this one didn't. */
    private void tryToWrite() {
        try {
            write();
        } catch (IOException e) {
            log.warn("{}'s phone can't write its journal", recording.athleteId(), e);
        }
    }

    private void write() throws IOException {
        var bytes = ByteBuffer.wrap(pending.toString().getBytes(StandardCharsets.US_ASCII));
        try (var channel = FileChannel.open(file, StandardOpenOption.CREATE, StandardOpenOption.WRITE)) {
            channel.truncate(length);                          // what a write that broke off has left
            long end = length;
            while (bytes.hasRemaining()) {
                end += channel.write(bytes, end);
            }
            channel.force(true);
            length = end;
        }
        pending.setLength(0);
        written = recording.lastEntry().toEpochMilli();
    }

    private static Journal read(Path file, Duration every) throws IOException {
        var text = Files.readString(file, StandardCharsets.ISO_8859_1);         // every byte is a character: nothing to fail on
        int whole = text.lastIndexOf('\n') + 1;
        var lines = text.substring(0, whole).lines().map(line -> line.split(" ", -1)).toList();
        if (lines.size() < 2 || !lines.getFirst()[0].equals("A") || !lines.get(1)[0].equals("S")
                || !lines.get(1)[1].equals(State.STARTED.name())) {
            throw new IllegalStateException("it has no start");
        }
        var first = lines.getFirst();
        var recording = new Recording(UUID.fromString(first[1]), first[2], Type.valueOf(first[3]), Boolean.parseBoolean(first[4]),
                Instant.ofEpochMilli(Long.parseLong(lines.get(1)[2])));
        if (!file.getFileName().toString().equals(recording.athleteId() + "~" + recording.id() + SUFFIX)) {
            throw new IllegalStateException("it is another recording's");
        }
        var journal = new Journal(file, every, recording);
        lines.stream().skip(2).forEach(journal::again);
        journal.length = whole;
        journal.written = recording.lastEntry().toEpochMilli();
        return journal;
    }

    private void again(String[] line) {
        var fits = switch (line[0]) {
            case "P" -> recording.take(new Point(Double.parseDouble(line[1]), Double.parseDouble(line[2]), Long.parseLong(line[3])));
            case "S" -> {
                var at = Instant.ofEpochMilli(Long.parseLong(line[2]));
                yield recording.press(State.valueOf(line[1]), at) && recording.states().getLast().at().equals(at);
            }
            case "R" -> {
                refusal = line[1];
                yield true;
            }
            default -> false;
        };
        if (!fits) {
            throw new IllegalStateException("a line that can't follow the one before");
        }
    }

    private static void putAside(Path file, Exception why) {
        try {
            Files.move(file, file.resolveSibling(file.getFileName() + ".damaged"));
            log.warn("a journal can't be read and was put aside: {}", file.getFileName(), why);
        } catch (IOException e) {
            e.addSuppressed(why);
            log.warn("a journal can be neither read nor put aside: {}", file.getFileName(), e);
        }
    }
}
