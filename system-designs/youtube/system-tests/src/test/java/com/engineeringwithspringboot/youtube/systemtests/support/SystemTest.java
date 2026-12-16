package com.engineeringwithspringboot.youtube.systemtests.support;

import java.nio.file.Path;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.TestInstance;
import tools.jackson.databind.JsonNode;

/**
 * One system per test class: {@link #configure} chooses the options; the tests act as uploaders and viewers (through
 * the gateway, straight to storage, from the edge) and assert on what each part reports. Each test uses its own
 * videos.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
public abstract class SystemTest {

    /** How long processing a test video may take (a few seconds of ffmpeg on a laptop; CI runners are slower). */
    protected static final Duration PROCESSING = Duration.ofSeconds(90);

    protected SystemUnderTest system;
    protected Api api;
    protected Uploader uploader;
    protected final Hooks hooks = new Hooks();

    /** The episode's options. */
    protected void configure(SystemUnderTest.Builder system) {
    }

    @BeforeAll
    void startSystem() {
        var builder = SystemUnderTest.builder().bean(Service.PROCESSING, hooks);
        configure(builder);
        system = builder.start();
        api = new Api(system.uri(Service.GATEWAY));
        uploader = new Uploader(api);
    }

    @AfterAll
    void stopSystem() {
        if (system != null) {
            system.close();
        }
    }

    /** Uploads a file and waits until the video is READY; returns the video as a viewer sees it. */
    protected JsonNode uploadAndProcess(String title, Path file) {
        var id = uploader.upload(title, file);
        return api.awaitStatus(id, "READY", PROCESSING);
    }

    protected static UUID id(JsonNode video) {
        return UUID.fromString(video.get("id").asString());
    }
}
