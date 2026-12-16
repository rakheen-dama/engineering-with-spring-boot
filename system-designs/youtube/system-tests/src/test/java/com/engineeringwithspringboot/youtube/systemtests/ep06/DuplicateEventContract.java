package com.engineeringwithspringboot.youtube.systemtests.ep06;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.youtube.systemtests.support.Hooks;
import com.engineeringwithspringboot.youtube.systemtests.support.Infra;
import com.engineeringwithspringboot.youtube.systemtests.support.Media;
import com.engineeringwithspringboot.youtube.systemtests.support.Service;
import com.engineeringwithspringboot.youtube.systemtests.support.SystemTest;
import com.engineeringwithspringboot.youtube.systemtests.support.SystemUnderTest;
import com.engineeringwithspringboot.youtube.systemtests.support.Workflows;
import java.time.Duration;
import org.junit.jupiter.api.Test;

/**
 * Episode 6's contract: storage announces each upload at least once (S3: "designed to be delivered at least once",
 * sometimes a minute or more late), and however many times it does, a video is processed once. The test delivers
 * the upload's event twice more, as storage would after losing processing-service's acknowledgement: once while the
 * video is being processed, once after its processing finished. Every extra run would transcode the whole video again
 * (18 transcodes for a 12 s video).
 */
public abstract class DuplicateEventContract extends SystemTest {

    static final int TASKS = 6 * 3;

    protected abstract String dedupe();

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.PROCESSING, "processing.dedupe", dedupe());
    }

    @Test
    void aVideoIsProcessedOnceHoweverOftenItsUploadIsAnnounced() throws InterruptedException {
        var id = uploader.upload("Duplicates", Media.camcorder(12, 2000));
        var videoId = id.toString();
        var reached = hooks.hold(videoId, 1);
        assertThat(Hooks.await(reached, PROCESSING)).as("processing started").isTrue();
        var event = await().atMost(Duration.ofSeconds(10)).until(
                () -> Infra.EVENTS.delivered(system.bucket()).stream()
                        .filter(d -> d.body().contains(videoId)).findFirst(), java.util.Optional::isPresent).get();

        int during = Infra.EVENTS.redeliver(event.body());       // a duplicate while the video is processing
        hooks.release();
        api.awaitStatus(id, "READY", PROCESSING);
        // The run finishes after the video is READY (it still deletes its work files): the late duplicate comes
        // once every run so far has closed.
        await().atMost(PROCESSING).until(() -> hooks.runs(videoId).stream()
                .allMatch(workflowId -> Workflows.describe(workflowId).closed()));
        int after = Infra.EVENTS.redeliver(event.body());        // and one after it has finished

        var runs = hooks.runs(videoId);
        await().atMost(PROCESSING).until(() -> hooks.transcodesFinished(videoId) >= runs.size() * TASKS);
        System.out.printf("%s: duplicates answered %d and %d; runs %s; %d transcodes%n", dedupe(), during, after, runs,
                hooks.transcodesStarted(videoId));
        assertThat(during).as("processing-service's answer to the duplicate during processing").isEqualTo(204);
        assertThat(after).as("its answer to the duplicate after").isEqualTo(204);
        assertThat(hooks.transcodesStarted(videoId))
                .as("transcodes for one 12 s video (%d tasks); workflow runs started: %s", TASKS, runs)
                .isEqualTo(TASKS);
        assertThat(api.video(id).get("status").asString()).isEqualTo("READY");
    }
}
