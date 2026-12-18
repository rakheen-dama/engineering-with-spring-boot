package com.engineeringwithspringboot.showcase.youtube.video.clips;

import io.swagger.v3.oas.annotations.media.Schema;

public record Refusal(
        @Schema(allowableValues = {"not-a-video", "no-picture", "too-long", "picture-too-large", "too-demanding", "damaged",
                "gave-up"}) String reason,
        @Schema(description = "ready to show") String text) {
}
