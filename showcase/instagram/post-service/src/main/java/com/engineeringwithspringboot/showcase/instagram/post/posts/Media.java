package com.engineeringwithspringboot.showcase.instagram.post.posts;

import com.fasterxml.jackson.annotation.JsonValue;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.util.List;

/**
 * What processing has published for a post, as it reports it (contracts/schemas/ready.schema.json) and as the table keeps it. Files are
 * named below {@code media/<draft id>/}, and plainly: the edge lets nothing else through.
 */
public record Media(
        @NotNull @Min(2) Integer width, @NotNull @Min(2) Integer height,
        @NotNull @Size(max = 1024) @Pattern(regexp = "data:image/webp;base64,[A-Za-z0-9+/]+={0,2}", message = "must be a WebP data URI") String preview,
        @NotNull @Size(min = 1, max = 3) List<@NotNull @Valid Picture> pictures,
        @Valid Video video) {

    private static final String PLAIN = "[A-Za-z0-9_-]+([./][A-Za-z0-9_-]+)*";

    public record Picture(@NotNull @Min(2) @Max(1080) Integer width, @NotNull @Min(2) Integer height,
                          @NotNull @Size(max = 200) @Pattern(regexp = PLAIN, message = "must be a plain file name") String webp,
                          @NotNull @Size(max = 200) @Pattern(regexp = PLAIN, message = "must be a plain file name") String jpeg) {
    }

    public record Video(@NotNull @Size(max = 200) @Pattern(regexp = PLAIN, message = "must be a plain file name") String playlist,
                        @NotNull @Positive Double seconds, @NotNull Boolean sound,
                        @NotNull @Size(min = 1, max = 3) List<@NotNull @Valid Quality> qualities) {
    }

    public record Quality(@NotNull QualityName name, @NotNull @Min(2) @Max(1280) Integer width, @NotNull @Min(2) @Max(1280) Integer height,
                          @NotNull @Min(1) Integer bitsPerSecond) {
    }

    public enum QualityName {
        P720("720p"), P480("480p"), P240("240p");

        private final String key;

        QualityName(String key) {
            this.key = key;
        }

        @JsonValue
        public String key() {
            return key;
        }
    }
}
