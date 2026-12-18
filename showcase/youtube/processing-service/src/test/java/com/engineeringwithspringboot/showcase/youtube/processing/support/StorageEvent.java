package com.engineeringwithspringboot.showcase.youtube.processing.support;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.UUID;

/** Storage's event as it really comes: contracts/examples/storage-event.json, for another clip. */
public final class StorageEvent {

    private StorageEvent() {
    }

    public static String of(UUID clipId, Instant completedAt) {
        try {
            return Files.readString(Path.of("../contracts/examples/storage-event.json"))
                    .replace("6f1c9d3e-2b4a-4c8d-9e0f-1a2b3c4d5e6f", clipId.toString())
                    .replace("2026-12-18T19:05:32.427Z", completedAt.toString());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
