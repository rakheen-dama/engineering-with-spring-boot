package com.engineeringwithspringboot.strava.phone;

import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("phone")
public record PhoneProperties(URI gatewayUrl, Recording recording, Path storageDir, Duration journalInterval,
                              Sync sync, int chunkPoints, int attempts, Duration backoff, boolean autoSync,
                              boolean uploadRoute, Playback playback, Duration playbackDelay, String demoOrigin) {

    public PhoneProperties {
        if (recording == Recording.ONLINE && sync != Sync.APPEND) {
            throw new IllegalArgumentException("phone.recording=online is the source's first API: phone.sync=append");
        }
    }

    /** Episode 4: where the points of a run are while it goes on. */
    public enum Recording { ONLINE, MEMORY, JOURNAL }

    /** Episode 5: how a saved activity is sent. */
    public enum Sync { APPEND, IDEMPOTENT }

    /** Episode 8b: where a followed friend is drawn. */
    public enum Playback { LATEST, BUFFERED }
}
