package com.engineeringwithspringboot.showcase.youtube.video.clips;

import com.engineeringwithspringboot.showcase.youtube.video.people.Bench;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.time.Instant;
import java.util.UUID;

/**
 * A clip as its row has it, and as Redis keeps it. {@code processing}, the finished run as JSON, is large and only for its
 * maker, so Redis keeps it apart and whoever reads the clip from there gets null.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record Clip(UUID id, String maker, Bench bench, String title, String summary, Status status, int version,
                   long sizeBytes, int requests, Instant createdAt, Instant uploadedAt, Instant readyAt,
                   Double lengthSeconds, Published published, Refusal refusal, @JsonIgnore String processing) {

    @JsonIgnore
    public boolean isReady() {
        return status == Status.READY;
    }
}
