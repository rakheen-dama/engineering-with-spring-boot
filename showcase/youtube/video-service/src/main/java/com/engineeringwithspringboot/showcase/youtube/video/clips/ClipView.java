package com.engineeringwithspringboot.showcase.youtube.video.clips;

import com.engineeringwithspringboot.showcase.youtube.video.people.Bench;
import com.engineeringwithspringboot.showcase.youtube.video.support.Fact;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** A clip as the API shows it. */
@Schema(name = "Clip")
public record ClipView(
        UUID id, String title, String summary, Bench bench,
        @Schema(type = "string", allowableValues = {"unfinished", "finishing", "uploaded", "processing", "ready", "refused"})
        Status status,
        @Schema(nullable = true, description = "the source file's; null unless the caller made it") Long sizeBytes,
        Instant createdAt,
        @Schema(nullable = true) Instant uploadedAt,
        @Schema(nullable = true) Instant readyAt,
        @Schema(nullable = true, description = "once ready") Double lengthSeconds,
        @Schema(nullable = true, format = "uri", description = "once ready") String stillUrl,
        @Schema(nullable = true, description = "while unfinished; as reported, storage isn't asked") Progress upload,
        @Schema(nullable = true, description = "when refused") Refusal refusal,
        @Schema(nullable = true, description = "once ready or refused, for its maker only: how it went") Processing processing,
        @Schema(description = "one more with every change") int version,
        List<Fact> facts) {

    @Schema(name = "UploadProgress")
    public record Progress(int parts, int stored) {
    }
}
