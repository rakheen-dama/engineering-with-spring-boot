package com.engineeringwithspringboot.showcase.strava.companions.people;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * The file {@code seeded}: a line for each thing Fellmark has been told about the people, written once it has answered. What is
 * in it is never said again, so a friendship somebody has withdrawn since stays withdrawn, also when the telling was
 * interrupted halfway.
 */
final class Said {

    private final Path file;
    private final Set<String> lines = new LinkedHashSet<>();

    Said(Path directory) {
        this.file = directory.resolve("seeded");
        try {
            Files.createDirectories(directory);
            if (Files.exists(file)) {
                var text = Files.readString(file, StandardCharsets.ISO_8859_1);
                text.substring(0, text.lastIndexOf('\n') + 1).lines().forEach(lines::add);     // a torn last line wasn't said
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    boolean nothing() {
        return lines.isEmpty();
    }

    boolean contains(String line) {
        return lines.contains(line);
    }

    void add(String line) {
        lines.add(line);
        write();
    }

    /** Fellmark doesn't know them any more: its database is a new one. */
    void startAnew() {
        lines.clear();
        write();
    }

    /** All of it each time: two dozen short lines, and no torn one to mend. */
    private void write() {
        var next = file.resolveSibling("seeded.next");
        try {
            Files.writeString(next, String.join("\n", lines) + (lines.isEmpty() ? "" : "\n"));
            try (var channel = FileChannel.open(next, StandardOpenOption.WRITE)) {
                channel.force(true);
            }
            Files.move(next, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
