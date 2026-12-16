package com.engineeringwithspringboot.youtube.systemtests.ep07;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.youtube.systemtests.support.Hooks;
import com.engineeringwithspringboot.youtube.systemtests.support.Media;
import com.engineeringwithspringboot.youtube.systemtests.support.Service;
import com.engineeringwithspringboot.youtube.systemtests.support.SystemTest;
import com.engineeringwithspringboot.youtube.systemtests.support.SystemUnderTest;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;

/**
 * Episode 7's contract: a popular video's metadata is read many times and changes a handful of times. (1) A thousand
 * views of one video cost Postgres at most two reads. (2) The first view after processing finishes says READY: a
 * viewer is never told "processing" about a video that is ready. Postgres reads are video-service's own count of the
 * queries it ran for a video.
 */
public abstract class MetadataCacheContract extends SystemTest {

    protected abstract String cache();

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.VIDEO, "video.cache.mode", cache());
    }

    @Test
    void aThousandViewsOfAVideoCostPostgresAtMostTwoReads() {
        var video = uploadAndProcess("Hot", Media.camcorder(12, 2000));
        var id = id(video);

        long before = metadataReads();
        for (int i = 0; i < 1000; i++) {
            api.video(id);
        }
        long reads = metadataReads() - before;

        System.out.printf("%s: %d Postgres reads for 1,000 views%n", cache(), reads);
        assertThat(reads).as("Postgres reads for 1,000 views of one video").isLessThanOrEqualTo(2);
    }

    @Test
    void theFirstViewAfterProcessingFinishesSaysReady() throws Exception {
        var id = uploader.upload("Fresh", Media.camcorder(12, 2000));
        var reached = hooks.hold(id.toString(), 1);
        assertThat(Hooks.await(reached, PROCESSING)).isTrue();
        assertThat(api.video(id).get("status").asString()).isEqualTo("PROCESSING");   // a viewer is early
        hooks.release();

        // Processing finished: Postgres says READY (read directly, not through the API).
        await().atMost(PROCESSING).until(() -> status(id).equals("READY"));

        assertThat(api.video(id).get("status").asString()).as("what the next viewer is told").isEqualTo("READY");
    }

    private long metadataReads() {
        return RestClient.create(system.uri(Service.VIDEO).toString()).get().uri("/internal/stats")
                .header("Authorization", "Bearer " + SystemUnderTest.INTERNAL_TOKEN).retrieve()
                .body(tools.jackson.databind.JsonNode.class).get("metadataReads").asLong();
    }

    private String status(UUID id) throws java.sql.SQLException {
        try (var connection = system.connectVideos();
             var statement = connection.prepareStatement("SELECT status FROM videos WHERE id = ?")) {
            statement.setObject(1, id);
            try (var rs = statement.executeQuery()) {
                rs.next();
                return rs.getString(1);
            }
        }
    }
}
