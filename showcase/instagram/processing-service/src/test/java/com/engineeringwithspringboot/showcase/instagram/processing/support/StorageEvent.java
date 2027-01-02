package com.engineeringwithspringboot.showcase.instagram.processing.support;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.UUID;

/** Storage's event as it really comes: contracts/examples/storage-event.json, for another draft. */
public final class StorageEvent {

    private StorageEvent() {
    }

    public static String of(UUID draftId, Instant completedAt) {
        try {
            return Files.readString(Path.of("../contracts/examples/storage-event.json"))
                    .replace("68b01820-e322-8411-a35b-786c75cc72bc", draftId.toString())
                    .replace("2027-01-02T09:14:31.427Z", completedAt.toString());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
