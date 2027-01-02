package com.engineeringwithspringboot.showcase.instagram.feed.neighbours;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;

/** A post as post-service shows it (contracts/openapi/public-api.yaml), passed on as it is. */
@JsonIgnoreProperties(ignoreUnknown = true)
@Schema(requiredProperties = {"id", "authorId", "caption", "kind", "createdAt", "width", "height", "preview", "pictures", "video"})
public record Post(String id, String authorId, String caption, @Schema(allowableValues = {"photo", "video"}) String kind, Instant createdAt,
                   int width, int height, @Schema(description = "tiny: show it blurred until the file is there") String preview,
                   @Schema(description = "the smallest first") List<Picture> pictures,
                   @Schema(description = "null for a photo", types = {"object", "null"}) Video video) {

    @JsonIgnoreProperties(ignoreUnknown = true)
    @Schema(requiredProperties = {"width", "height", "webpUrl", "jpegUrl"})
    public record Picture(int width, int height, String webpUrl, String jpegUrl) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    @Schema(requiredProperties = {"playlistUrl", "seconds", "sound", "qualities"})
    public record Video(@Schema(description = "HLS, all qualities") String playlistUrl, double seconds, boolean sound,
                        @Schema(description = "the largest first") List<Quality> qualities) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    @Schema(requiredProperties = {"name", "width", "height", "bitsPerSecond"})
    public record Quality(@Schema(allowableValues = {"720p", "480p", "240p"}) String name, int width, int height, int bitsPerSecond) {
    }
}
