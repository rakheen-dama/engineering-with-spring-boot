package com.engineeringwithspringboot.youtube.systemtests.ep04;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.youtube.systemtests.support.Hooks;
import com.engineeringwithspringboot.youtube.systemtests.support.Media;
import com.engineeringwithspringboot.youtube.systemtests.support.Service;
import com.engineeringwithspringboot.youtube.systemtests.support.SystemTest;
import com.engineeringwithspringboot.youtube.systemtests.support.SystemUnderTest;
import java.time.Duration;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;

/**
 * Episode 4's contract: transcoding, the expensive part, runs as many independent pieces of work that (1) run at the
 * same time when there are free workers, and (2) survive a worker dying, redoing only what it had in flight. A
 * 12 s video is 6 chunks, so 18 transcodes over the 3-rung ladder; each processing instance runs up to 4 at once.
 * Counts come from the transcodes themselves (every ffmpeg run, on any instance), not from timings.
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
public abstract class PipelineContract extends SystemTest {

    static final int SLOTS = 4;
    static final int TASKS = 6 * 3;

    protected abstract String pipeline();

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.PROCESSING, "processing.pipeline", pipeline())
                .set(Service.PROCESSING, "processing.temporal.transcode-slots", SLOTS);
    }

    @Test
    @Order(1)
    void transcodesRunInParallel() {
        hooks.waitForOverlap(Duration.ofSeconds(5));
        try {
            var video = uploadAndProcess("Parallel", Media.camcorder(12, 2000));

            var id = id(video).toString();
            assertThat(hooks.peak(id)).as("the most transcodes of the video that ran at once").isGreaterThanOrEqualTo(2);
            assertThat(hooks.transcodesStarted(id)).as("transcodes").isEqualTo(TASKS);
        } finally {
            hooks.waitForOverlap(Duration.ZERO);
        }
    }

    @Test
    @Order(2)
    void aWorkerThatDiesCostsOnlyTheTranscodesItHadInFlight() throws InterruptedException {
        var file = Media.camcorder(12, 2000);
        var id = uploader.upload("Crash", file);
        // Hold the 15th transcode: most of the work is done when the instance running it dies.
        var reached = hooks.hold(id.toString(), 15);
        try {
            assertThat(Hooks.await(reached, PROCESSING)).as("the 15th transcode started").isTrue();
            system.stop(Service.PROCESSING);                       // the instance dies mid-transcode
            system.startInstance(Service.PROCESSING, "processing-b");
        } finally {
            hooks.release();
        }

        api.awaitStatus(id, "READY", PROCESSING);

        int redone = hooks.transcodesStarted(id.toString()) - TASKS;
        System.out.printf("%s: %d transcodes for %d tasks (%d redone)%n", pipeline(),
                hooks.transcodesStarted(id.toString()), TASKS, redone);
        assertThat(redone).as("transcodes redone after the crash (at most the %d the instance could have had in flight)",
                SLOTS).isLessThanOrEqualTo(SLOTS);
    }
}
