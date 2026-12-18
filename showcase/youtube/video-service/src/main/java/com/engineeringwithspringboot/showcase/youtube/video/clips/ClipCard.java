package com.engineeringwithspringboot.showcase.youtube.video.clips;

import com.engineeringwithspringboot.showcase.youtube.video.people.Bench;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;

/** A ready clip in a list. */
public record ClipCard(UUID id, String title, String summary, Bench bench, double lengthSeconds,
                       @Schema(format = "uri", description = "a picture of it, at the edge, signed like the playlist")
                       String stillUrl,
                       Instant readyAt) {
}
