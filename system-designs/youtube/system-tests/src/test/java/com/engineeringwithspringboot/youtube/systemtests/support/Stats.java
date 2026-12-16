package com.engineeringwithspringboot.youtube.systemtests.support;

import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;

/** video-service's own counts (its /internal/stats, with processing-service's token). */
public final class Stats {

    private Stats() {
    }

    public static JsonNode of(SystemUnderTest system) {
        return RestClient.create(system.uri(Service.VIDEO).toString()).get().uri("/internal/stats")
                .header("Authorization", "Bearer " + SystemUnderTest.INTERNAL_TOKEN)
                .retrieve().body(JsonNode.class);
    }
}
