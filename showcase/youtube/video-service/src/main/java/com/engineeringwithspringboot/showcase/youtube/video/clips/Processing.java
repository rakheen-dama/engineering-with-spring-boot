package com.engineeringwithspringboot.showcase.youtube.video.clips;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;

/** One finished run, as processing-service reports it. Kept with the clip, because Temporal forgets. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record Processing(
        @NotNull @Size(max = 100) String workflowId,
        @NotNull @Pattern(regexp = "finished") @Schema(allowableValues = {"running", "finished"}) String state,
        @NotNull @Size(min = 5, max = 5) List<@NotNull @Valid Step> steps,
        @Valid Pieces pieces,
        @NotNull @Size(max = 3) List<@NotNull @Valid Row> qualities) {

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Step(
            @NotNull @Pattern(regexp = "uploaded|checked|cut|transcoded|published")
            @Schema(allowableValues = {"uploaded", "checked", "cut", "transcoded", "published"}) String step,
            @NotNull @Pattern(regexp = "waiting|running|done|failed")
            @Schema(allowableValues = {"waiting", "running", "done", "failed"}) String state,
            Instant startedAt, Instant endedAt) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Pieces(@NotNull @Min(0) Integer total, @NotNull @Min(0) Integer done, @NotNull @Min(0) Integer tries) {
    }

    /** One quality's pieces, in order. */
    @Schema(name = "PieceRow")
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Row(
            @NotNull @Pattern(regexp = Quality.NAMES) @Schema(allowableValues = {"720p", "480p", "240p"}) String name,
            @NotNull List<@NotNull @Valid Piece> pieces) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Piece(
            @NotNull @Pattern(regexp = "waiting|running|done")
            @Schema(allowableValues = {"waiting", "running", "done"}) String state,
            @NotNull @Min(0) Integer tries) {
    }
}
