package com.engineeringwithspringboot.strava.phone.sync;

import com.engineeringwithspringboot.strava.phone.PhoneProperties;
import com.engineeringwithspringboot.strava.phone.recording.Recorder;
import com.engineeringwithspringboot.strava.phone.recording.Recording;
import java.time.Duration;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Saves a finished recording: its points in chunks, then the activity itself. A request that gets no answer is sent
 * again after a growing pause; a sync that gives up is continued later from the first point not confirmed. The
 * recorder may forget the recording only once the server says that it has all of it.
 */
@Component
public class Uploader {

    private static final Logger log = LoggerFactory.getLogger(Uploader.class);

    private final Protocol protocol;
    private final Recorder recorder;
    private final PhoneProperties properties;

    Uploader(Protocol protocol, Recorder recorder, PhoneProperties properties) {
        this.protocol = protocol;
        this.recorder = recorder;
        this.properties = properties;
    }

    /** Whether the recording is saved on the server, and so gone from the phone. */
    public boolean upload(Recording recording) {
        try {
            retrying(() -> {
                protocol.start(recording);
                return null;
            });
            uploadPoints(recording);
            var missing = retrying(() -> protocol.complete(recording));
            for (int round = 1; missing.isPresent(); round++) {
                if (round >= properties.attempts() || !recorder.keepsPoints() || !properties.uploadRoute()) {
                    throw new SyncException("the server still misses point " + missing.getAsInt(), null);
                }
                recording.confirmed(missing.getAsInt());
                pause(properties.backoff());
                uploadPoints(recording);
                missing = retrying(() -> protocol.complete(recording));
            }
            recorder.synced(recording);
            return true;
        } catch (SyncException e) {
            log.info("{}'s activity {} stays on the phone for now: {}", recording.athleteId(), recording.id(),
                    e.getMessage());
            return false;
        }
    }

    private void uploadPoints(Recording recording) {
        if (!recorder.keepsPoints() || !properties.uploadRoute()) {
            return;
        }
        var points = recording.points();
        while (recording.confirmed() < points.size()) {
            int first = recording.confirmed();
            var chunk = points.subList(first, Math.min(points.size(), first + properties.chunkPoints()));
            retrying(() -> {
                protocol.points(recording, first, chunk);
                return null;
            });
            recording.confirmed(first + chunk.size());
        }
    }

    private <T> T retrying(Supplier<T> request) {
        for (int attempt = 1; ; attempt++) {
            try {
                return request.get();
            } catch (SyncException e) {
                if (attempt >= properties.attempts()) {
                    throw e;
                }
                pause(properties.backoff().multipliedBy(1L << (attempt - 1)));
            }
        }
    }

    /** Between half and all of {@code most}, so a million phones that lost the server together don't return together. */
    private static void pause(Duration most) {
        try {
            Thread.sleep(most.dividedBy(2).plusMillis(ThreadLocalRandom.current().nextLong(most.toMillis() / 2 + 1)));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new SyncException("interrupted", e);
        }
    }
}
