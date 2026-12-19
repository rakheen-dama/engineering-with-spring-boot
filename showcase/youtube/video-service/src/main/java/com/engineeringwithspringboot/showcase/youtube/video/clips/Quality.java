package com.engineeringwithspringboot.showcase.youtube.video.clips;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

@JsonIgnoreProperties(ignoreUnknown = true)
public record Quality(
        @NotNull @Pattern(regexp = Quality.NAMES) @Schema(allowableValues = {"720p", "480p", "240p"}) String name,
        @NotNull @Min(2) @Max(1280) Integer width,
        @NotNull @Min(2) @Max(1280) Integer height,
        @NotNull @Min(1) @Schema(description = "at its most, with sound") Integer bitsPerSecond) {

    static final String NAMES = "720p|480p|240p";
}
