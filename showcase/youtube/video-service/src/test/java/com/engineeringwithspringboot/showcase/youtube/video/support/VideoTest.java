package com.engineeringwithspringboot.showcase.youtube.video.support;

import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** The service as it runs, against its own database as its own user. Tests share it and use clips of their own. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.config.name=video-service", "management.server.port=0", "management.tracing.export.enabled=false",
        "LOG_FORMAT=", "VIDEO_DB_PASSWORD=" + Postgres.PASSWORD, "REDIS_PASSWORD=test-password",
        "VIDEO_STORAGE_SECRET=test-storage-secret", "EDGE_SECRET=test-edge-secret",
        "GATEWAY_TO_VIDEO_TOKEN=" + VideoTest.GATEWAY, "PROCESSING_TO_VIDEO_TOKEN=" + VideoTest.PROCESSING})
public abstract class VideoTest {

    public static final String GATEWAY = "test-token-gateway-to-video";
    public static final String PROCESSING = "test-token-processing-to-video";

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("VIDEO_DB_URL", () -> Postgres.url("videos"));
    }
}
