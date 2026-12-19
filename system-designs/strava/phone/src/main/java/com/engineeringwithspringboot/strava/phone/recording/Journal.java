package com.engineeringwithspringboot.strava.phone.recording;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * A recording's file: a line per thing that happened, only ever added to, and forced to the storage with each write.
 * <pre>
 * A 0198... ada RUN true          the activity
 * S STARTED 2026-12-01T07:00:00Z  a button
 * P -33.918861 18.4233 2026-...   a point
 * </pre>
 * A phone can die in the middle of a write. The last line is then cut short; reading stops before it and cuts it off.
 */
final class Journal {

    record Recovered(Recording recording, Journal journal) {
    }

    private final Path file;
    private final StringBuilder pending = new StringBuilder();
    private Instant writtenUntil;

    private Journal(Path file, Instant writtenUntil) {
        this.file = file;
        this.writtenUntil = writtenUntil;
    }

    static Journal create(Path file, Recording recording) {
        var started = recording.states().getFirst();
        var journal = new Journal(file, started.at());
        journal.pending.append("A %s %s %s %s\n".formatted(recording.id(), recording.athleteId(), recording.type(),
                recording.shared()));
        journal.add(started);
        journal.write(started.at());
        return journal;
    }

    Instant writtenUntil() {
        return writtenUntil;
    }

    void add(GpsPoint point) {
        pending.append("P ").append(point.lat()).append(' ').append(point.lon()).append(' ').append(point.at())
                .append('\n');
    }

    void add(StateChange change) {
        pending.append("S ").append(change.state()).append(' ').append(change.at()).append('\n');
    }

    void write(Instant until) {
        try (var channel = FileChannel.open(file, StandardOpenOption.CREATE, StandardOpenOption.APPEND)) {
            var bytes = ByteBuffer.wrap(pending.toString().getBytes(StandardCharsets.UTF_8));
            while (bytes.hasRemaining()) {
                channel.write(bytes);
            }
            channel.force(false);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        pending.setLength(0);
        writtenUntil = until;
    }

    /** Empty if the phone died before even the first line was whole. */
    static Optional<Recovered> read(Path file) throws IOException {
        var text = Files.readString(file);
        int whole = text.lastIndexOf('\n') + 1;
        if (whole < text.length()) {
            try (var channel = FileChannel.open(file, StandardOpenOption.WRITE)) {
                channel.truncate(text.substring(0, whole).getBytes(StandardCharsets.UTF_8).length);
            }
        }
        Recording recording = null;
        Instant last = null;
        for (var line : text.substring(0, whole).lines().toList()) {
            var parts = line.split(" ");
            switch (parts[0]) {
                case "A" -> recording = new Recording(UUID.fromString(parts[1]), parts[2], parts[3],
                        Boolean.parseBoolean(parts[4]));
                case "S" -> recording.add(new StateChange(StateChange.State.valueOf(parts[1]),
                        last = Instant.parse(parts[2])));
                case "P" -> recording.add(new GpsPoint(Double.parseDouble(parts[1]), Double.parseDouble(parts[2]),
                        last = Instant.parse(parts[3])));
                default -> throw new IllegalStateException("not a journal line: " + line);
            }
        }
        if (recording == null || recording.states().isEmpty()) {
            Files.delete(file);
            return Optional.empty();
        }
        return Optional.of(new Recovered(recording, new Journal(file, last)));
    }
}
