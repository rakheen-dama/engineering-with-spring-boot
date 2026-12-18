package com.engineeringwithspringboot.showcase.youtube.video.people;

import io.swagger.v3.oas.annotations.media.Schema;

public record Bench(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) String id,
                    @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String name) {
}
